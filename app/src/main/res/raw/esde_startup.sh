# Installed by ES-DE Game Sync. ES-DE runs this when it starts.
# It waits for the app to ask for a restart, then ends ES-DE so that it
# reopens with the new game list. The app only asks while ES-DE is on screen.
dir=/storage/emulated/0/ES-DE/scripts
rm -f "$dir/esde-game-sync.reload"
: > "$dir/esde-game-sync.started"

# Climb from this script to the ES-DE process. Android hides the details of
# ES-DE itself, so it is the first parent that cannot be read.
esde=$PPID
while [ -r /proc/$esde/status ]; do
    next=""
    while read -r key value; do
        [ "$key" = "PPid:" ] && next=$value
    done < /proc/$esde/status
    esde=$next
done
[ "${esde:-0}" -gt 1 ] || exit 0

(
    while kill -0 "$esde"; do
        if [ -e "$dir/esde-game-sync.reload" ]; then
            rm -f "$dir/esde-game-sync.reload"
            kill -9 "$esde"
            exit 0
        fi
        sleep 1
    done
) </dev/null >/dev/null 2>&1 &
exit 0
