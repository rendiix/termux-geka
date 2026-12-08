#!/usr/bin/env python3
"""Augment an official Termux bootstrap-*.zip with .deb packages and gitstatusd binaries."""

import argparse
import hashlib
import io
import os
import re
import tarfile
import zipfile

TERMUX_USR_PREFIX = "data/data/com.termux/files/usr"
TERMUX_LIST_HEADER = [
    "/.",
    "/data",
    "/data/data",
    "/data/data/com.termux",
    "/data/data/com.termux/files",
    "/data/data/com.termux/files/usr",
]
SYMLINK_SEP = "\u2190"


def parse_ar_archive(deb_bytes: bytes) -> dict[str, bytes]:
    """Parse a GNU ar archive (.deb) into a mapping of stripped member names to raw bytes."""
    if not deb_bytes.startswith(b"!<arch>\n"):
        raise ValueError("Invalid ar archive header")
    members: dict[str, bytes] = {}
    pos = 8
    length = len(deb_bytes)
    while pos < length:
        if pos + 60 > length:
            raise ValueError("Truncated ar member header")
        header = deb_bytes[pos : pos + 60]
        if header[58:60] != b"`\n":
            raise ValueError(f"Invalid ar header magic at offset {pos}")
        name = header[:16].decode("ascii", errors="strict").strip().rstrip("/")
        size = int(header[48:58].decode("ascii", errors="strict").strip())
        data_start = pos + 60
        data_end = data_start + size
        if data_end > length:
            raise ValueError(f"Truncated ar member data for {name}")
        members[name] = deb_bytes[data_start:data_end]
        pos = data_end + (size % 2)
    return members


def normalize_tar_path(name: str) -> str:
    """Normalize a tar member path by stripping leading './' and '/' and trailing '/'."""
    cleaned = name
    while cleaned.startswith("./"):
        cleaned = cleaned[2:]
    return cleaned.strip("/")


def extract_deb(
    deb_path: str,
    existing_files: set[str],
    existing_dirs: set[str],
    symlinks_lines: list[str],
    status_text: str,
) -> tuple[dict[str, bytes], set[str], str]:
    """Extract a .deb package into bootstrap-relative entries and dpkg metadata."""
    with open(deb_path, "rb") as f:
        deb_bytes = f.read()

    ar_members = parse_ar_archive(deb_bytes)
    control_bytes = next(
        (data for name, data in ar_members.items() if name.startswith("control.tar")),
        None,
    )
    data_bytes = next(
        (data for name, data in ar_members.items() if name.startswith("data.tar")),
        None,
    )
    if control_bytes is None or data_bytes is None:
        raise ValueError(f"Missing control.tar or data.tar in {deb_path}")

    control_text: str | None = None
    md5sums_text: str | None = None
    conffiles_text: str | None = None

    with tarfile.open(fileobj=io.BytesIO(control_bytes), mode="r:*") as ctar:
        for member in ctar.getmembers():
            if not member.isfile():
                continue
            leaf = normalize_tar_path(member.name)
            payload = ctar.extractfile(member)
            assert payload is not None
            raw = payload.read().decode("utf-8", errors="strict")
            if leaf == "control":
                control_text = raw
            elif leaf == "md5sums":
                md5sums_text = raw
            elif leaf == "conffiles":
                conffiles_text = raw
            elif leaf in ("preinst", "postinst", "prerm", "postrm", "triggers"):
                raise ValueError(
                    f"Unsupported maintainer script '{leaf}' in {deb_path}; cannot merge offline"
                )

    if not control_text:
        raise ValueError(f"Missing control file in {deb_path}")

    pkg_match = re.search(r"(?m)^Package:\s*(\S+)\s*$", control_text)
    if not pkg_match:
        raise ValueError(f"Missing Package field in {deb_path}")
    pkg_name = pkg_match.group(1)

    if re.search(rf"(?m)^Package:\s*{re.escape(pkg_name)}\s*$", status_text):
        raise ValueError(f"Package '{pkg_name}' already exists in var/lib/dpkg/status")

    added_files: dict[str, bytes] = {}
    added_dirs: set[str] = set()
    list_entries: list[str] = list(TERMUX_LIST_HEADER)
    list_seen: set[str] = set(TERMUX_LIST_HEADER)
    file_md5s: dict[str, str] = {}
    computed_md5sums: list[str] = []
    prefix_slash = TERMUX_USR_PREFIX + "/"

    def record_list_path(full_usr_path: str) -> None:
        parts = full_usr_path.split("/")
        # Rebuild parent paths under /data/data/com.termux/files/usr/...
        for idx in range(7, len(parts) + 1):
            sub = "/".join(parts[:idx])
            if sub not in list_seen:
                list_seen.add(sub)
                list_entries.append(sub)

    with tarfile.open(fileobj=io.BytesIO(data_bytes), mode="r:*") as dtar:
        for member in dtar.getmembers():
            norm = normalize_tar_path(member.name)
            if not norm or norm == TERMUX_USR_PREFIX or not norm.startswith(prefix_slash):
                continue
            relpath = norm[len(prefix_slash) :]
            if not relpath:
                continue

            full_usr_path = "/" + TERMUX_USR_PREFIX + "/" + relpath
            record_list_path(full_usr_path)

            if member.isdir():
                dir_entry = relpath + "/"
                if dir_entry not in existing_dirs:
                    added_dirs.add(dir_entry)
            elif member.isfile():
                if relpath in existing_files or relpath in added_files:
                    raise ValueError(
                        f"File collision in bootstrap while merging {pkg_name}: {relpath}"
                    )
                fobj = dtar.extractfile(member)
                assert fobj is not None
                content = fobj.read()
                added_files[relpath] = content
                md5hex = hashlib.md5(content).hexdigest()
                file_md5s[full_usr_path] = md5hex
                computed_md5sums.append(f"{md5hex}  {TERMUX_USR_PREFIX}/{relpath}")
            elif member.issym():
                symlinks_lines.append(f"{member.linkname}{SYMLINK_SEP}./{relpath}")
            elif member.islnk():
                target_norm = normalize_tar_path(member.linkname)
                if not target_norm.startswith(prefix_slash):
                    raise ValueError(f"Unsupported hardlink target {member.linkname} in {deb_path}")
                target_rel = target_norm[len(prefix_slash) :]
                if target_rel not in added_files:
                    raise ValueError(f"Hardlink target not found yet: {target_rel}")
                if relpath in existing_files or relpath in added_files:
                    raise ValueError(
                        f"File collision in bootstrap while merging {pkg_name}: {relpath}"
                    )
                content = added_files[target_rel]
                added_files[relpath] = content
                md5hex = hashlib.md5(content).hexdigest()
                file_md5s[full_usr_path] = md5hex
                computed_md5sums.append(f"{md5hex}  {TERMUX_USR_PREFIX}/{relpath}")
            else:
                raise ValueError(f"Unsupported tar entry type for {norm} in {deb_path}")

    added_files[f"var/lib/dpkg/info/{pkg_name}.list"] = (
        "\n".join(list_entries) + "\n"
    ).encode("utf-8")

    md5_content = (
        md5sums_text
        if md5sums_text is not None
        else ("\n".join(computed_md5sums) + "\n")
    )
    added_files[f"var/lib/dpkg/info/{pkg_name}.md5sums"] = md5_content.encode("utf-8")

    stanza_lines = [control_text.strip(), "Status: install ok installed"]
    if conffiles_text is not None:
        added_files[f"var/lib/dpkg/info/{pkg_name}.conffiles"] = conffiles_text.encode("utf-8")
        conf_lines = []
        for raw_line in conffiles_text.splitlines():
            cf_path = raw_line.strip()
            if not cf_path:
                continue
            if cf_path not in file_md5s:
                raise ValueError(f"Conffile {cf_path} missing from data.tar in {deb_path}")
            conf_lines.append(f" {cf_path} {file_md5s[cf_path]}")
        if conf_lines:
            stanza_lines.append("Conffiles:\n" + "\n".join(conf_lines))

    updated_status = status_text.rstrip() + "\n\n" + "\n".join(stanza_lines) + "\n\n"
    return added_files, added_dirs, updated_status


def extract_gitstatus_binaries(tarball_paths: list[str]) -> dict[str, bytes]:
    """Extract gitstatusd-* executables from one or more .tar.gz archives."""
    binaries: dict[str, bytes] = {}
    for tpath in tarball_paths:
        with tarfile.open(tpath, "r:gz") as tf:
            found = False
            for member in tf.getmembers():
                if not member.isfile():
                    continue
                base = os.path.basename(member.name)
                if base.startswith("gitstatusd-"):
                    fobj = tf.extractfile(member)
                    assert fobj is not None
                    binaries[f"libexec/termux-preconfig/gitstatus/{base}"] = fobj.read()
                    found = True
            if not found:
                raise ValueError(f"No gitstatusd-* binary found in {tpath}")
    return binaries


def augment_bootstrap(
    upstream_zip: str,
    output_zip: str,
    deb_paths: list[str],
    gitstatus_paths: list[str],
) -> None:
    """Create an augmented bootstrap zip atomically."""
    existing_entries: list[tuple[zipfile.ZipInfo, bytes]] = []
    existing_files: set[str] = set()
    existing_dirs: set[str] = set()
    symlinks_text = ""
    status_text = ""

    with zipfile.ZipFile(upstream_zip, "r") as zin:
        for info in zin.infolist():
            data = zin.read(info.filename)
            if info.filename == "SYMLINKS.txt":
                symlinks_text = data.decode("utf-8", errors="strict")
                continue
            if info.filename == "var/lib/dpkg/status":
                status_text = data.decode("utf-8", errors="strict")
                continue
            existing_entries.append((info, data))
            if info.is_dir():
                existing_dirs.add(info.filename)
            else:
                existing_files.add(info.filename)

    if not symlinks_text or not status_text:
        raise ValueError(f"Missing SYMLINKS.txt or var/lib/dpkg/status in {upstream_zip}")

    symlinks_lines = [line for line in symlinks_text.splitlines() if line.strip()]

    all_new_files: dict[str, bytes] = {}
    all_new_dirs: set[str] = set()

    for deb_path in deb_paths:
        pkg_files, pkg_dirs, status_text = extract_deb(
            deb_path=deb_path,
            existing_files=existing_files | set(all_new_files.keys()),
            existing_dirs=existing_dirs | all_new_dirs,
            symlinks_lines=symlinks_lines,
            status_text=status_text,
        )
        all_new_files.update(pkg_files)
        all_new_dirs.update(pkg_dirs)

    gs_files = extract_gitstatus_binaries(gitstatus_paths)
    for relpath, content in gs_files.items():
        if relpath in existing_files or relpath in all_new_files:
            raise ValueError(f"Collision for gitstatusd path {relpath}")
        all_new_files[relpath] = content

    os.makedirs(os.path.dirname(os.path.abspath(output_zip)), exist_ok=True)
    tmp_out = output_zip + ".tmp"
    with zipfile.ZipFile(tmp_out, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=6) as zout:
        for info, data in existing_entries:
            new_info = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            new_info.compress_type = zipfile.ZIP_DEFLATED
            new_info.external_attr = info.external_attr
            zout.writestr(new_info, data)

        for d in sorted(all_new_dirs):
            zinfo = zipfile.ZipInfo(d)
            zinfo.external_attr = 0o40755 << 16
            zout.writestr(zinfo, b"")

        for relpath in sorted(all_new_files.keys()):
            zout.writestr(relpath, all_new_files[relpath])

        zout.writestr("SYMLINKS.txt", ("\n".join(symlinks_lines) + "\n").encode("utf-8"))
        zout.writestr("var/lib/dpkg/status", status_text.encode("utf-8"))

    os.replace(tmp_out, output_zip)


def main() -> None:
    parser = argparse.ArgumentParser(description="Augment Termux bootstrap zip for offline Zsh.")
    parser.add_argument("--upstream", required=True, help="Path to upstream bootstrap-<arch>.zip")
    parser.add_argument("--output", required=True, help="Output path for augmented bootstrap zip")
    parser.add_argument("--deb", action="append", default=[], help="Path to .deb package to merge")
    parser.add_argument(
        "--gitstatus",
        action="append",
        default=[],
        help="Path to gitstatusd-*.tar.gz archive to include",
    )
    args = parser.parse_args()
    augment_bootstrap(args.upstream, args.output, args.deb, args.gitstatus)


if __name__ == "__main__":
    main()
