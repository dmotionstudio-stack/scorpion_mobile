// The orb (or the humanoid) of Scorpion for desktop (orb.js, humanoid.js: the same files), inside the phone app. The app drives it by
// calling window.setOrb({ state, level, accent, look, lines, style, glow }) and is told about a tap by Android.tap().
const stage = document.getElementById('stage');
const report = (message) => { try { window.Android?.problem?.(String(message)); } catch { /* the app is not listening */ } };

window.addEventListener('error', (e) => report('error: ' + (e.message || e.error)));
window.addEventListener('unhandledrejection', (e) => report('promise: ' + ((e.reason && e.reason.message) || e.reason)));

// What the graphics are like on this phone (shown in the app's diagnostics).
try {
  const probe = document.createElement('canvas');
  const gl = probe.getContext('webgl2') || probe.getContext('webgl');
  if (!gl) {
    report('WebGL is not available in this web view');
  } else {
    const ext = gl.getExtension('WEBGL_debug_renderer_info');
    const name = ext ? gl.getParameter(ext.UNMASKED_RENDERER_WEBGL) : 'unknown graphics';
    const half = Boolean(gl.getExtension('EXT_color_buffer_half_float') || gl.getExtension('EXT_color_buffer_float'));
    window.Android?.info?.(`${typeof WebGL2RenderingContext !== 'undefined' && gl instanceof WebGL2RenderingContext ? 'WebGL 2' : 'WebGL 1'}, ${name}, half-float targets ${half ? 'yes' : 'no'}`);
  }
} catch (err) {
  report('graphics check failed: ' + (err && err.message));
}

let orb = null;
let kind = '';
let building = null;
let state = '';
let accent = '';

async function make(look, msg, options) {
  return look === 'humanoid'
    ? import('./humanoid.js').then(({ createHumanoid }) => createHumanoid(stage, { ...options, lines: msg.lines, style: msg.style, glow: msg.glow }))
    : import('./orb.js').then(({ createOrb }) => createOrb(stage, options));
}

async function build(msg) {
  const look = msg.look === 'humanoid' ? 'humanoid' : 'classic';
  if (orb && kind === look) return orb;
  if (building) return building;
  building = (async () => {
    try { orb?.dispose(); } catch (err) { report('dispose failed: ' + (err && err.message)); }
    stage.textContent = '';
    orb = null;
    kind = '';
    // The light kind of graphics ('low'): a phone's graphics chip is shared with everything else, and the picture is small.
    const options = { accent: msg.accent, quality: 'low' };
    let used = look;
    try {
      orb = await make(look, msg, options);
    } catch (err) {
      report(`${look} could not start: ${err && err.message}`);
      if (look !== 'classic') {
        // The humanoid did not start: show the orb instead, so there is always something.
        stage.textContent = '';
        used = 'classic';
        orb = await make('classic', msg, options);
      } else {
        throw err;
      }
    }
    kind = used;
    accent = msg.accent || '';
    orb.setFrameCap?.(30);
    orb.start();
    state = '';
    return orb;
  })().finally(() => { building = null; });
  return building;
}

window.setOrb = async (msg) => {
  try {
    const o = await build(msg);
    if (msg.accent && o.setAccent && msg.accent !== accent) { o.setAccent(msg.accent); accent = msg.accent; }
    if (msg.state && msg.state !== state) { state = msg.state; o.setState(state); }
    o.setLevel?.(msg.level || 0);
  } catch (err) {
    report('orb failed: ' + (err && err.message || err));
  }
};

// The picture follows the size of the view (the app makes it small in the chat and full-screen in the orb screen).
// Face tracking: where the person's face is (the app calls these), and a reaction (hello, yes, no).
window.setGaze = (x, y) => { orb?.setGaze?.(x, y); };
window.react = (kind) => {
  if (!orb) return;
  if (orb.react) orb.react(kind); // the humanoid waves, nods or shakes its head
  else orb.pulse?.(kind === 'shake' ? 'alert' : kind === 'wave' ? 'info' : 'ok'); // the orb sends out a ring
};

window.addEventListener('resize', () => window.dispatchEvent(new Event('orb-resize')));
stage.addEventListener('click', () => window.Android?.tap?.());
window.Android?.ready?.();
