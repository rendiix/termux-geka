# Termux Geka shell integration for Fish (OSC 7 CWD + OSC 133 prompt/command markers)
if status is-interactive; and not set -q TERMUX_SHELL_INTEGRATION_DISABLED
    function _termux_osc7 --on-variable PWD
        set -l encoded (string escape --style=url -- "$PWD")
        printf '\e]7;file://%s%s\a' (hostname) "$encoded"
    end

    function _termux_osc133_prompt --on-event fish_prompt
        printf '\e]133;A\a'
    end

    function _termux_osc133_preexec --on-event fish_preexec
        printf '\e]133;C\a'
    end

    function _termux_osc133_postexec --on-event fish_postexec
        printf '\e]133;D;%d\a' $status
    end

    _termux_osc7
end
