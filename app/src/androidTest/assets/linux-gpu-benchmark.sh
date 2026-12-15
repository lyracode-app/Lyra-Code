# Opt-in test under Debian PRoot. Only load a local page in a disposable profile.
set -eu
dir=$(mktemp -d)
trap 'rm -rf -- "$dir"' EXIT
export XDG_RUNTIME_DIR="$dir"
cat >"$dir/test.html" <<'EOF'
<!doctype html><body style="margin:0;overflow:hidden"><canvas></canvas><script>
const canvas = document.querySelector("canvas")
canvas.width = innerWidth
canvas.height = innerHeight
const useGL = location.hash === "#webgl"
const ctx = useGL ? null : canvas.getContext("2d")
let gl, start = performance.now(), frames = 0, seconds = 0
function probe(target) {
    gl = target.getContext("webgl")
    if (!gl) return console.log("LYRA_GL unavailable")
    gl.clearColor(1, 0, 0, 1)
    gl.clear(gl.COLOR_BUFFER_BIT)
    const pixel = new Uint8Array(4)
    gl.readPixels(0, 0, 1, 1, gl.RGBA, gl.UNSIGNED_BYTE, pixel)
    const ext = gl.getExtension("WEBGL_debug_renderer_info")
    console.log("LYRA_GL " + (ext && gl.getParameter(ext.UNMASKED_RENDERER_WEBGL)))
    console.log("LYRA_PIXEL " + pixel + " err=" + gl.getError())
}
if (useGL) probe(canvas)
function frame(t) {
    if (t - start >= 1000) {
        document.title = "LYRA_FPS " + seconds + " " + Math.round(frames * 1000 / (t - start))
            + " " + innerWidth + "x" + innerHeight
        console.log(document.title)
        frames = 0
        start = t
        if (++seconds === 5 && !useGL) probe(document.createElement("canvas"))
    }
    const x = t % 1500 * canvas.width / 1500
    if (useGL) {
        gl.disable(gl.SCISSOR_TEST)
        gl.clearColor(.1, .2, .3, 1)
        gl.clear(gl.COLOR_BUFFER_BIT)
        gl.enable(gl.SCISSOR_TEST)
        gl.scissor(x, 0, 90, canvas.height)
        gl.clearColor(.4, .8, .6, 1)
        gl.clear(gl.COLOR_BUFFER_BIT)
    } else {
        ctx.fillStyle = "#102638"
        ctx.fillRect(0, 0, canvas.width, canvas.height)
        ctx.fillStyle = "#60cca0"
        ctx.fillRect(x, 0, 90, canvas.height)
        ctx.fillStyle = "white"
        ctx.font = "32px monospace"
        ctx.fillText(document.title, 80, 100)
    }
    frames++
    requestAnimationFrame(frame)
}
requestAnimationFrame(frame)
</script>
EOF
command -v chromium
for scene in canvas webgl; do
    if [ "$scene" = webgl ] && [ "${GALLIUM_DRIVER:-}" != virpipe ]; then continue; fi
    echo "LYRA_SCENE $scene"
    status=0
    timeout -k 2 12 chromium --user-data-dir="$dir/$scene" --no-sandbox --disable-dev-shm-usage \
        --no-first-run --disable-background-networking --enable-logging=stderr --kiosk \
        --window-size=1280,720 --noerrdialogs "file://$dir/test.html#$scene" >"$dir/log" 2>&1 || status=$?
    grep -E 'LYRA_|GPU process exited unexpectedly' "$dir/log" || true
    [ "$status" = 124 ] && grep -Eq 'LYRA_FPS [6-9] [1-9][0-9]* 1280x720' "$dir/log" || exit 1
    if [ "${GALLIUM_DRIVER:-}" = virpipe ]; then
        grep -q 'LYRA_PIXEL 255,0,0,255 err=0' "$dir/log" || exit 1
        grep -i 'LYRA_GL .*virgl' "$dir/log" >/dev/null || exit 1
        if grep -q 'GPU process exited unexpectedly' "$dir/log"; then exit 1; fi
    fi
done
echo LYRA_BENCH_COMPLETE