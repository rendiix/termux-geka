package com.termux.app.terminal.split

import android.system.Os
import java.io.File
import java.nio.charset.StandardCharsets

internal object PaneIpcCliInstaller {

    fun writeEnvFile(prefixDir: File, port: Int, token: String) {
        try {
            val binDir = File(prefixDir, "bin")
            if (!binDir.isDirectory) return
            val runDir = File(prefixDir, "var/run")
            if (!runDir.exists()) runDir.mkdirs()
            val envFile = File(runDir, "termux-pane.env")
            val tmpFile = File(runDir, "termux-pane.env.tmp")
            val content = "TERMUX_PANE_PORT=$port\nTERMUX_PANE_TOKEN=$token\n"
            writeRestrictedFile(tmpFile, content.toByteArray(StandardCharsets.UTF_8), 0b110_000_000)
            if (!tmpFile.renameTo(envFile)) {
                writeRestrictedFile(envFile, content.toByteArray(StandardCharsets.UTF_8), 0b110_000_000)
                tmpFile.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun writeRestrictedFile(target: File, bytes: ByteArray, mode: Int) {
        if (target.exists()) {
            target.delete()
        }
        target.createNewFile()
        chmodSafe(target, mode)
        target.writeBytes(bytes)
        chmodSafe(target, mode)
    }

    fun writeCliScriptIfReady(prefixDir: File) {
        try {
            val binDir = File(prefixDir, "bin")
            if (!binDir.isDirectory) return
            val scriptFile = File(binDir, "termux-pane")
            val expected = buildCliScript(prefixDir.path)
            if (scriptFile.isFile) {
                val existing = try {
                    scriptFile.readText(StandardCharsets.UTF_8)
                } catch (_: Throwable) {
                    null
                }
                if (existing == expected) {
                    chmodSafe(scriptFile, 0b111_101_101) // 0755
                    return
                }
            }
            val tmpScript = File(binDir, "termux-pane.tmp")
            writeRestrictedFile(tmpScript, expected.toByteArray(StandardCharsets.UTF_8), 0b111_101_101)
            if (!tmpScript.renameTo(scriptFile)) {
                writeRestrictedFile(scriptFile, expected.toByteArray(StandardCharsets.UTF_8), 0b111_101_101)
                tmpScript.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun chmodSafe(file: File, mode: Int) {
        try {
            Os.chmod(file.absolutePath, mode)
            return
        } catch (_: Throwable) {
        }
        val ownerOnly = (mode and 0b000_111_111) == 0
        file.setReadable((mode and 0b100_000_000) != 0, ownerOnly)
        file.setWritable((mode and 0b010_000_000) != 0, ownerOnly)
        file.setExecutable((mode and 0b001_000_000) != 0, ownerOnly)
    }

    fun buildCliScript(prefixPath: String = "/data/data/com.termux/files/usr"): String {
        val normalizedPrefix = prefixPath.trimEnd('/').ifEmpty { "/data/data/com.termux/files/usr" }
        return """#!${normalizedPrefix}/bin/bash
set -euo pipefail
IFS=${'$'}' \t\n'

PREFIX_DIR="${'$'}{PREFIX:-${normalizedPrefix}}"
case ":${'$'}{PATH:-}:" in
    *":${'$'}{PREFIX_DIR}/bin:"*) ;;
    *) PATH="${'$'}{PREFIX_DIR}/bin:${'$'}{PATH:-/system/bin}" ;;
esac
export PATH

ENV_FILE="${'$'}{PREFIX_DIR}/var/run/termux-pane.env"
if [ ! -r "${'$'}ENV_FILE" ]; then
    echo "termux-pane: TermuxService IPC env not found (${'$'}ENV_FILE). Open Termux first." >&2
    exit 1
fi
# shellcheck disable=SC1090
. "${'$'}ENV_FILE"

if [ -z "${'$'}{TERMUX_PANE_PORT:-}" ] || [ -z "${'$'}{TERMUX_PANE_TOKEN:-}" ]; then
    echo "termux-pane: invalid IPC env file." >&2
    exit 1
fi

BASE_URL="http://127.0.0.1:${'$'}TERMUX_PANE_PORT"

urlencode() {
    local LC_ALL=C
    local raw="${'$'}1"
    [ -z "${'$'}raw" ] && return 0
    if [[ "${'$'}raw" =~ ^[a-zA-Z0-9.~_-]+${'$'} ]]; then
        printf '%s' "${'$'}raw"
        return 0
    fi
    printf '%s' "${'$'}raw" | od -An -tx1 -v | awk '
        BEGIN { hex = "0123456789ABCDEF" }
        {
            for (i = 1; i <= NF; i++) {
                h = toupper(${'$'}i)
                v = (index(hex, substr(h, 1, 1)) - 1) * 16 + (index(hex, substr(h, 2, 1)) - 1)
                if ((v >= 48 && v <= 57) || (v >= 65 && v <= 90) || (v >= 97 && v <= 122) || v == 45 || v == 46 || v == 95 || v == 126) {
                    printf "%c", v
                } else {
                    printf "%%%s", h
                }
            }
        }
    '
}

usage() {
    cat <<'EOF'
Usage: termux-pane <command> [args...]

Commands:
  list [--json]                       List active panes and sessions
  ensure --name NAME [--split PRESET|auto] [--slot 1..4|auto] [--mode shell|viewer|exec|media] [--url URL_OR_PATH] [--no-focus] [--no-input] [--title TITLE]
                                      Idempotently create or reuse named pane without stealing focus
  write <target> [--clear] [--title TITLE] [--scroll bottom|top|keep] [<text...> | -]
                                      Write UTF-8/ANSI directly to viewer/pane screen (stdin if - or omitted)
  stream <target> [--title TITLE] [--scroll bottom|top|keep] [<text...> | -]
                                      Append incremental UTF-8/ANSI chunk directly to pane screen
  close <target | --prefix PREFIX>    Close target pane(s) and reflow split layout
  send <target> [--no-enter] <cmd..>  Send text/command live to target pane
  ctrl <target> <c|d|z|l|a-z>         Send Ctrl+<key> to target pane
  read [target] [lines]               Read last N lines (default: other, 50)
  run <target> [--timeout N] [--shell auto|posix|fish] <cmd..>  Execute live in target pane & print output
  split <1|2v|2h|3t|3l|4|auto> [target] [slot|auto] [--no-focus]
                                      Apply Windows 11-style split layout
  focus <target>                      Focus target pane/session
  new [--name NAME] [--split PRESET|auto] [--slot 1..4|auto] [--mode shell|viewer|exec|media] [--url URL_OR_PATH] [--no-focus] [--no-input] [--title TITLE]
                                      Create new session (optionally split)
  help                                Show this help

Targets: active | other | next | prev | P1..P4 | 1..N | <session-name>
EOF
}

cmd="${'$'}{1:-help}"
if [ "${'$'}#" -gt 0 ]; then
    shift
fi

case "${'$'}cmd" in
    help|-h|--help)
        usage
        ;;
    list|ls)
        fmt=""
        if [ "${'$'}{1:-}" = "--json" ]; then
            fmt="?format=json"
        fi
        exec curl -sS --fail-with-body -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" "${'$'}BASE_URL/v1/list${'$'}fmt"
        ;;
    send)
        if [ "${'$'}#" -lt 1 ]; then
            echo "Usage: termux-pane send <target> [--no-enter] <command...>" >&2
            exit 2
        fi
        target="${'$'}1"
        shift
        enter=1
        explicit_args=0
        while [ "${'$'}#" -gt 0 ]; do
            case "${'$'}1" in
                --no-enter)
                    enter=0
                    shift
                    ;;
                --)
                    explicit_args=1
                    shift
                    break
                    ;;
                *)
                    break
                    ;;
            esac
        done
        if [ "${'$'}#" -eq 0 ] || { [ "${'$'}explicit_args" -eq 0 ] && [ "${'$'}{1:-}" = "-" ]; }; then
            exec curl -sS --fail-with-body -X POST \
                -H "Expect:" \
                -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
                --data-binary @- \
                "${'$'}BASE_URL/v1/send?target=${'$'}(urlencode "${'$'}target")&enter=${'$'}enter" >/dev/null
        else
            printf '%s' "${'$'}*" | exec curl -sS --fail-with-body -X POST \
                -H "Expect:" \
                -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
                --data-binary @- \
                "${'$'}BASE_URL/v1/send?target=${'$'}(urlencode "${'$'}target")&enter=${'$'}enter" >/dev/null
        fi
        ;;
    ctrl)
        if [ "${'$'}#" -lt 2 ]; then
            echo "Usage: termux-pane ctrl <target> <c|d|z|l|a-z>" >&2
            exit 2
        fi
        exec curl -sS --fail-with-body -X POST \
            -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
            "${'$'}BASE_URL/v1/send?target=${'$'}(urlencode "${'$'}1")&ctrl=${'$'}(urlencode "${'$'}2")" >/dev/null
        ;;
    read)
        target="${'$'}{1:-other}"
        lines="${'$'}{2:-50}"
        exec curl -sS --fail-with-body \
            -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
            "${'$'}BASE_URL/v1/read?target=${'$'}(urlencode "${'$'}target")&lines=${'$'}(urlencode "${'$'}lines")"
        ;;
    run)
        if [ "${'$'}#" -lt 1 ]; then
            echo "Usage: termux-pane run <target> [--timeout N] [--shell auto|posix|fish] <command...>" >&2
            exit 2
        fi
        target="${'$'}1"
        shift
        timeout=30
        shell_mode=""
        explicit_args=0
        while [ "${'$'}#" -gt 0 ]; do
            case "${'$'}1" in
                --timeout)
                    if [ "${'$'}#" -lt 2 ]; then
                        echo "Usage: termux-pane run <target> [--timeout N] [--shell auto|posix|fish] <command...>" >&2
                        exit 2
                    fi
                    timeout="${'$'}2"
                    shift 2
                    ;;
                --shell)
                    if [ "${'$'}#" -lt 2 ]; then
                        echo "Usage: termux-pane run <target> [--timeout N] [--shell auto|posix|fish] <command...>" >&2
                        exit 2
                    fi
                    shell_mode="${'$'}2"
                    shift 2
                    ;;
                --)
                    explicit_args=1
                    shift
                    break
                    ;;
                *)
                    break
                    ;;
            esac
        done
        hdr_file="${'$'}(mktemp)"
        body_file="${'$'}(mktemp)"
        trap 'rm -f "${'$'}hdr_file" "${'$'}body_file"' EXIT
        run_query="target=${'$'}(urlencode "${'$'}target")&timeout=${'$'}(urlencode "${'$'}timeout")"
        if [ -n "${'$'}shell_mode" ]; then
            run_query="${'$'}run_query&shell=${'$'}(urlencode "${'$'}shell_mode")"
        fi
        if [ "${'$'}#" -eq 0 ] || { [ "${'$'}explicit_args" -eq 0 ] && [ "${'$'}{1:-}" = "-" ]; }; then
            http_code="${'$'}(curl -sS -D "${'$'}hdr_file" -o "${'$'}body_file" -w '%{http_code}' -X POST \
                -H "Expect:" \
                -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
                --data-binary @- \
                "${'$'}BASE_URL/v1/run?${'$'}run_query")"
        else
            http_code="${'$'}(printf '%s' "${'$'}*" | curl -sS -D "${'$'}hdr_file" -o "${'$'}body_file" -w '%{http_code}' -X POST \
                -H "Expect:" \
                -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
                --data-binary @- \
                "${'$'}BASE_URL/v1/run?${'$'}run_query")"
        fi
        cat "${'$'}body_file"
        rc="${'$'}(awk -F': ' 'tolower(${'$'}1)=="x-termux-exit-code"{gsub(/\r/,"",${'$'}2); print ${'$'}2}' "${'$'}hdr_file" | tail -n1)"
        if [ "${'$'}http_code" -ge 400 ]; then
            exit "${'$'}{rc:-1}"
        fi
        exit "${'$'}{rc:-0}"
        ;;
    split)
        preset=""
        target="active"
        slot=""
        focus_flag=""
        positional=()
        while [ "${'$'}#" -gt 0 ]; do
            case "${'$'}1" in
                --no-focus) focus_flag="0"; shift ;;
                --focus) focus_flag="1"; shift ;;
                --slot) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; slot="${'$'}2"; shift 2 ;;
                --target) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; target="${'$'}2"; shift 2 ;;
                *) positional+=("${'$'}1"); shift ;;
            esac
        done
        if [ "${'$'}{#positional[@]}" -lt 1 ]; then
            echo "Usage: termux-pane split <1|2v|2h|3t|3l|4|auto> [target] [slot|auto] [--no-focus]" >&2
            exit 2
        fi
        preset="${'$'}{positional[0]}"
        if [ "${'$'}{#positional[@]}" -ge 2 ]; then
            target="${'$'}{positional[1]}"
        fi
        if [ "${'$'}{#positional[@]}" -ge 3 ] && [ -z "${'$'}slot" ]; then
            slot="${'$'}{positional[2]}"
        fi
        split_q="preset=${'$'}(urlencode "${'$'}preset")&target=${'$'}(urlencode "${'$'}target")"
        if [ -n "${'$'}slot" ]; then
            split_q="${'$'}split_q&slot=${'$'}(urlencode "${'$'}slot")"
        fi
        if [ -n "${'$'}focus_flag" ]; then
            split_q="${'$'}split_q&focus=${'$'}focus_flag"
        fi
        exec curl -sS --fail-with-body -X POST \
            -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
            "${'$'}BASE_URL/v1/split?${'$'}split_q" >/dev/null
        ;;
    focus)
        if [ "${'$'}#" -lt 1 ]; then
            echo "Usage: termux-pane focus <target>" >&2
            exit 2
        fi
        exec curl -sS --fail-with-body -X POST \
            -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
            "${'$'}BASE_URL/v1/focus?target=${'$'}(urlencode "${'$'}1")" >/dev/null
        ;;
    new|ensure)
        endpoint="/v1/${'$'}cmd"
        name=""
        split=""
        slot=""
        mode=""
        focus_flag=""
        input_flag=""
        title=""
        remain_flag=""
        exec_cmd=""
        media_url=""
        while [ "${'$'}#" -gt 0 ]; do
            case "${'$'}1" in
                --name) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; name="${'$'}2"; shift 2 ;;
                --split) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; split="${'$'}2"; shift 2 ;;
                --slot) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; slot="${'$'}2"; shift 2 ;;
                --mode) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; mode="${'$'}2"; shift 2 ;;
                --title) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; title="${'$'}2"; shift 2 ;;
                --cmd) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; exec_cmd="${'$'}2"; shift 2 ;;
                --url) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; media_url="${'$'}2"; shift 2 ;;
                --no-focus) focus_flag="0"; shift ;;
                --focus) focus_flag="1"; shift ;;
                --no-input) input_flag="0"; shift ;;
                --input) input_flag="1"; shift ;;
                --remain-on-exit) remain_flag="1"; shift ;;
                --*) echo "Unknown flag: ${'$'}1" >&2; exit 2 ;;
                *)
                    if [ "${'$'}cmd" = "ensure" ] && [ -z "${'$'}name" ]; then
                        name="${'$'}1"
                        shift
                    else
                        echo "Unknown argument: ${'$'}1" >&2
                        exit 2
                    fi
                    ;;
            esac
        done
        if [ "${'$'}cmd" = "ensure" ] && [ -z "${'$'}name" ]; then
            echo "Usage: termux-pane ensure --name <NAME> [--split PRESET|auto] [--slot 1..4|auto] [--mode shell|viewer|exec|media] [--url URL_OR_PATH] [--no-focus] [--no-input] [--title TITLE]" >&2
            exit 2
        fi
        if [ -n "${'$'}media_url" ]; then
            case "${'$'}media_url" in
                http://youtube.com/*|https://youtube.com/*|http://www.youtube.com/*|https://www.youtube.com/*|http://m.youtube.com/*|https://m.youtube.com/*|http://music.youtube.com/*|https://music.youtube.com/*|http://youtu.be/*|https://youtu.be/*)
                    if command -v yt-dlp >/dev/null 2>&1; then
                        resolved_url="${'$'}(yt-dlp --no-playlist -f 'best[ext=mp4][height<=720]/best[height<=720]/best' -g "${'$'}media_url" 2>/dev/null | awk 'NR==1{print}' || true)"
                        if [ -n "${'$'}resolved_url" ]; then
                            media_url="${'$'}resolved_url"
                        fi
                    fi
                    ;;
                *://*|/*)
                    ;;
                *)
                    if command -v realpath >/dev/null 2>&1; then
                        resolved_path="${'$'}(realpath -m "${'$'}media_url" 2>/dev/null || true)"
                        if [ -n "${'$'}resolved_path" ]; then
                            media_url="${'$'}resolved_path"
                        else
                            media_url="${'$'}PWD/${'$'}media_url"
                        fi
                    else
                        media_url="${'$'}PWD/${'$'}media_url"
                    fi
                    ;;
            esac
        fi
        q="name=${'$'}(urlencode "${'$'}name")&split=${'$'}(urlencode "${'$'}split")"
        if [ -n "${'$'}slot" ]; then q="${'$'}q&slot=${'$'}(urlencode "${'$'}slot")"; fi
        if [ -n "${'$'}mode" ]; then q="${'$'}q&mode=${'$'}(urlencode "${'$'}mode")"; fi
        if [ -n "${'$'}focus_flag" ]; then q="${'$'}q&focus=${'$'}focus_flag"; fi
        if [ -n "${'$'}input_flag" ]; then q="${'$'}q&input=${'$'}input_flag"; fi
        if [ -n "${'$'}title" ]; then q="${'$'}q&title=${'$'}(urlencode "${'$'}title")"; fi
        if [ -n "${'$'}remain_flag" ]; then q="${'$'}q&remain_on_exit=${'$'}remain_flag"; fi
        if [ -n "${'$'}exec_cmd" ]; then q="${'$'}q&cmd=${'$'}(urlencode "${'$'}exec_cmd")"; fi
        if [ -n "${'$'}media_url" ]; then q="${'$'}q&url=${'$'}(urlencode "${'$'}media_url")"; fi
        exec curl -sS --fail-with-body -X POST \
            -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
            "${'$'}BASE_URL${'$'}endpoint?${'$'}q"
        ;;
    write|stream)
        if [ "${'$'}#" -lt 1 ]; then
            echo "Usage: termux-pane ${'$'}cmd <target> [--clear] [--title TITLE] [--scroll bottom|top|keep] [<text...> | -]" >&2
            exit 2
        fi
        target="${'$'}1"
        shift
        clear_flag=0
        scroll_mode=""
        title=""
        explicit_args=0
        endpoint="/v1/write"
        if [ "${'$'}cmd" = "stream" ]; then
            endpoint="/v1/stream"
        fi
        while [ "${'$'}#" -gt 0 ]; do
            case "${'$'}1" in
                --clear) clear_flag=1; shift ;;
                --stream) endpoint="/v1/stream"; shift ;;
                --title) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; title="${'$'}2"; shift 2 ;;
                --scroll) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; scroll_mode="${'$'}2"; shift 2 ;;
                --) explicit_args=1; shift; break ;;
                -*)
                    if [ "${'$'}1" = "-" ]; then
                        break
                    fi
                    echo "Unknown flag: ${'$'}1" >&2
                    exit 2
                    ;;
                *) break ;;
            esac
        done
        wq="target=${'$'}(urlencode "${'$'}target")&clear=${'$'}clear_flag"
        if [ -n "${'$'}scroll_mode" ]; then wq="${'$'}wq&scroll=${'$'}(urlencode "${'$'}scroll_mode")"; fi
        if [ -n "${'$'}title" ]; then wq="${'$'}wq&title=${'$'}(urlencode "${'$'}title")"; fi
        if [ "${'$'}#" -eq 0 ] || { [ "${'$'}explicit_args" -eq 0 ] && [ "${'$'}{1:-}" = "-" ]; }; then
            exec curl -sS --fail-with-body -X POST \
                -H "Expect:" \
                -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
                --data-binary @- \
                "${'$'}BASE_URL${'$'}endpoint?${'$'}wq" >/dev/null
        else
            printf '%s' "${'$'}*" | exec curl -sS --fail-with-body -X POST \
                -H "Expect:" \
                -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
                --data-binary @- \
                "${'$'}BASE_URL${'$'}endpoint?${'$'}wq" >/dev/null
        fi
        ;;
    close)
        if [ "${'$'}#" -lt 1 ]; then
            echo "Usage: termux-pane close <target | --prefix PREFIX>" >&2
            exit 2
        fi
        prefix=""
        target=""
        while [ "${'$'}#" -gt 0 ]; do
            case "${'$'}1" in
                --prefix) [ "${'$'}#" -lt 2 ] && { echo "Missing value for ${'$'}1" >&2; exit 2; }; prefix="${'$'}2"; shift 2 ;;
                --*) echo "Unknown flag: ${'$'}1" >&2; exit 2 ;;
                *) target="${'$'}1"; shift ;;
            esac
        done
        if [ -n "${'$'}prefix" ]; then
            cq="prefix=${'$'}(urlencode "${'$'}prefix")"
        elif [ -n "${'$'}target" ]; then
            cq="target=${'$'}(urlencode "${'$'}target")"
        else
            echo "Usage: termux-pane close <target | --prefix PREFIX>" >&2
            exit 2
        fi
        exec curl -sS --fail-with-body -X POST \
            -H "X-Termux-Pane-Token: ${'$'}TERMUX_PANE_TOKEN" \
            "${'$'}BASE_URL/v1/close?${'$'}cq" >/dev/null
        ;;
    *)
        echo "termux-pane: unknown command '${'$'}cmd'" >&2
        usage >&2
        exit 2
        ;;
esac
"""
    }
}
