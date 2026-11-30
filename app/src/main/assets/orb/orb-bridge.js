// The orb (or the humanoid) of Scorpion for desktop (orb.js, humanoid.js: the same files), inside the phone app. The app drives it by
// calling window.setOrb({ state, level, accent, look, lines, style, glow }) and is told about a tap by Android.tap().
const stage = document.getElementById('stage');

let orb = null;
let kind = '';
let building = null;
let state = '';
let accent = '';

async function build(msg) {
  const look = msg.look === 'humanoid' ? 'humanoid' : 'classic';
  if (orb && kind === look) return orb;
  if (building) return building;
  building = (async () => {
    orb?.dispose();
    stage.textContent = '';
    orb = null;
    // The light kind of graphics ('low'): a phone's graphics chip is shared with everything else, and the picture is small.
    const options = { accent: msg.accent, quality: 'low' };
    orb = look === 'humanoid'
      ? await import('./humanoid.js').then(({ createHumanoid }) => createHumanoid(stage, { ...options, lines: msg.lines, style: msg.style, glow: msg.glow }))
      : await import('./orb.js').then(({ createOrb }) => createOrb(stage, options));
    kind = look;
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
    window.Android?.problem?.(String(err && err.message || err));
  }
};

// The picture follows the size of the view (the app makes it small in the chat and full-screen in the orb screen).
window.addEventListener('resize', () => window.dispatchEvent(new Event('orb-resize')));
stage.addEventListener('click', () => window.Android?.tap?.());
window.Android?.ready?.();
