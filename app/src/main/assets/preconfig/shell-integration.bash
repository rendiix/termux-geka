# Termux Geka shell integration for Bash (OSC 7 CWD + OSC 133 prompt/command markers)
if [[ -t 1 && -z "${TERMUX_SHELL_INTEGRATION_DISABLED:-}" && -z "${_TERMUX_BASH_INTEGRATION_LOADED:-}" ]]; then
  _TERMUX_BASH_INTEGRATION_LOADED=1
  _termux_cmd_active=0

  _termux_osc7() {
    local LC_ALL=C encoded="" i ch hex
    local len=${#PWD}
    for (( i = 0; i < len; i++ )); do
      ch="${PWD:i:1}"
      case "$ch" in
        [A-Za-z0-9._~/-]) encoded+="$ch" ;;
        *) printf -v hex '%%%02X' "'$ch"; encoded+="$hex" ;;
      esac
    done
    printf '\e]7;file://%s%s\a' "${HOSTNAME:-localhost}" "$encoded"
  }

  _termux_preexec_trap() {
    [[ "${COMP_LINE:-}" != "" ]] && return
    [[ "$BASH_COMMAND" == "_termux_prompt_command" ]] && return
    if (( _termux_cmd_active == 0 )); then
      _termux_cmd_active=1
      printf '\e]133;C\a'
    fi
  }

  _termux_prompt_command() {
    local rc=$?
    if (( _termux_cmd_active == 1 )); then
      printf '\e]133;D;%d\a' "$rc"
      _termux_cmd_active=0
    fi
    printf '\e]133;A\a'
    _termux_osc7
  }

  trap '_termux_preexec_trap' DEBUG
  if [[ -z "${PROMPT_COMMAND:-}" ]]; then
    PROMPT_COMMAND="_termux_prompt_command"
  else
    PROMPT_COMMAND="_termux_prompt_command;${PROMPT_COMMAND}"
  fi
fi
