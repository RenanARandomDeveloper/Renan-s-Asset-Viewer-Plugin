import {el, loaded, loading, tooltips} from './ui.js';

tooltips();

const get = async path => (await fetch(path, {cache: 'no-store'})).json();
const {files, labels} = await get('sounds.json');
loading(labels.loading);

const icons = {
    play: 'M8 5v14l11-7z',
    pause: 'M7 5h4v14H7zm6 0h4v14h-4z',
    stop: 'M6 6h12v12H6z',
    previous: 'M6 5h2v14H6zm13 0v14l-9-7z',
    next: 'M16 5h2v14h-2zM5 5l9 7-9 7z',
    loop: 'M7 7h10v3l4-4-4-4v3H5v6h2zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2z',
    link: 'M3.9 12c0-1.71 1.39-3.1 3.1-3.1h4V7H7c-2.76 0-5 2.24-5 5s2.24 5 5 5h4v-1.9H7c-1.71 0-3.1-1.39-3.1-3.1zM8 13h8v-2H8v2zm9-6h-4v1.9h4c1.71 0 3.1 1.39 3.1 3.1s-1.39 3.1-3.1 3.1h-4V17h4c2.76 0 5-2.24 5-5s-2.24-5-5-5z',
    mute: 'M4 9v6h4l5 5V4L8 9zm11-1v8a4.5 4.5 0 0 0 0-8z',
    muted: 'M4 9v6h4l5 5V4L8 9zm11.4 0L14 10.4l1.6 1.6-1.6 1.6 1.4 1.4 1.6-1.6 1.6 1.6 1.4-1.4-1.6-1.6 1.6-1.6L18.6 9 17 10.6z'
};
const icon = (button, name) => {
    if (button.dataset.icon === name) return;
    button.dataset.icon = name;
    button.innerHTML = `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="${icons[name]}"/></svg>`;
};
const label = (node, text) => {
    if (node.ariaLabel !== text) node.title = node.ariaLabel = text;
};
const time = seconds => `${Math.floor(seconds / 60)}:${(seconds % 60).toFixed(1).padStart(4, '0')}`;

let state, peaks = [], peaksKey = '';

async function send(command) {
    render(await get(command));
}

const button = (name, command) => {
    const node = el('button', {onclick: () => send(command())});
    icon(node, name);
    label(node, labels[name]);
    return node;
};
const slider = (name, min, max, step) => {
    const input = el('input', {type: 'range', min, max, step, oninput: () => send(`${name}/${input.value}`)});
    label(input, labels[name]);
    return input;
};

const canvas = el('canvas', {tabIndex: 0, role: 'slider'});
label(canvas, labels.seek);
const clock = el('span'), info = el('span'), note = el('small', {role: 'alert'});
const previous = button('previous', () => `play/${(state.index + files.length - 1) % files.length}`);
const play = button('play', () => 'toggle');
const stop = button('stop', () => 'stop');
const next = button('next', () => `play/${(state.index + 1) % files.length}`);
const loop = button('loop', () => 'loop');
const link = button('link', () => 'link');
const mute = button('mute', () => 'mute');
const volume = slider('volume', 0, 100, 1), speed = slider('speed', 50, 200, 5), pitch = slider('pitch', 50, 200, 5);
const volumeText = el('output'), speedText = el('output'), pitchText = el('output');
const reset = (name, text) => {
    const node = el('button', {onclick: () => send(`${name}/100`)}, text);
    label(node, `${labels[name]}: 1.00×`);
    return node;
};
const speedReset = reset('speed', speedText);
const caption = key => el('span', {textContent: labels[key]});
const list = el('ul', {hidden: files.length < 2}, ...files.map((name, i) =>
    el('li', {}, el('button', {textContent: name, onclick: () => send(`play/${i}`)}))));
previous.hidden = next.hidden = files.length < 2;

document.body.append(
    canvas,
    el('div', {className: 'row between'}, clock, info),
    el('div', {className: 'row'}, previous, play, stop, next, loop, link),
    el('div', {className: 'params'},
        mute, volume, volumeText,
        caption('speed'), speed, speedReset,
        caption('pitch'), pitch, reset('pitch', pitchText)),
    note, list);

function draw() {
    const scale = devicePixelRatio, width = canvas.clientWidth, height = canvas.clientHeight;
    const pixels = [Math.round(width * scale), Math.round(height * scale)];
    if (canvas.width !== pixels[0] || canvas.height !== pixels[1]) [canvas.width, canvas.height] = pixels;
    const context = canvas.getContext('2d'), style = getComputedStyle(canvas);
    context.setTransform(scale, 0, 0, scale, 0, 0);
    context.clearRect(0, 0, width, height);
    const sound = state?.sound, played = sound?.length ? sound.position / sound.length : 0;
    const accent = style.getPropertyValue('--interfaceAccentColor') || '#93c54b';
    for (let x = 0; x < width; x += 4) {
        const from = Math.floor(x / width * peaks.length), to = Math.ceil((x + 4) / width * peaks.length);
        const peak = Math.max(0, ...peaks.slice(from, to));
        const bar = Math.max(2, Math.round(peak * (height - 4) / 4) * 4);
        const done = x / width < played;
        context.fillStyle = done ? accent : style.color;
        context.globalAlpha = done ? 1 : .35;
        context.fillRect(x, (height - bar) / 2, 3, bar);
    }
}

function render(next) {
    state = next;
    const sound = state.sound;
    if (!sound) return;
    if (sound.rate || sound.error) loaded();
    icon(play, sound.playing ? 'pause' : 'play');
    label(play, labels[sound.playing ? 'pause' : 'play']);
    icon(mute, state.muted ? 'muted' : 'mute');
    mute.ariaPressed = state.muted;
    loop.ariaPressed = state.loop;
    link.ariaPressed = state.linked;
    speed.disabled = speedReset.disabled = state.linked;
    if (!volume.matches(':active')) volume.value = state.volume;
    if (!speed.matches(':active')) speed.value = state.speed;
    if (!pitch.matches(':active')) pitch.value = state.pitch;
    volumeText.value = `${state.muted ? 0 : state.volume}%`;
    speedText.value = `${(state.speed / 100).toFixed(2)}×`;
    pitchText.value = `${(state.pitch / 100).toFixed(2)}×`;
    clock.textContent = `${time(sound.position)} / ${time(sound.length)}`;
    info.textContent = sound.rate
        ? `${sound.rate} Hz, ${sound.channels === 1 ? labels.mono : sound.channels === 2 ? labels.stereo : sound.channels}`
        : '';
    info.dataset.tip = sound.channels > 1 ? labels.stereo_hint : '';
    canvas.ariaValueText = clock.textContent;
    note.textContent = sound.error ? `${labels.error_sound} ${sound.error}` : '';
    [...list.children].forEach((item, i) => item.firstChild.ariaCurrent = i === state.index);
    draw();
}

async function refresh() {
    await send('state');
    const key = `${state.index}:${state.sound?.decoded}`;
    if (key !== peaksKey) {
        peaks = await get('peaks.json');
        if (peaks.length) peaksKey = key;
        draw();
    }
    setTimeout(refresh, 60);
}

const seek = fraction => send(`seek/${Math.round(Math.min(1, Math.max(0, fraction)) * 10000)}`);
const skip = seconds => state?.sound?.length && seek((state.sound.position + seconds) / state.sound.length);

canvas.onpointerdown = canvas.onpointermove = event => {
    if (!(event.buttons & 1)) return;
    canvas.setPointerCapture(event.pointerId);
    seek(event.offsetX / canvas.clientWidth);
};

onkeydown = event => {
    const control = event.target.matches('input, button');
    const action = {
        ' ': !control && (() => send('toggle')),
        ArrowLeft: event.target.type !== 'range' && (() => skip(-1)),
        ArrowRight: event.target.type !== 'range' && (() => skip(1)),
        ArrowUp: !control && (() => send(`volume/${Math.min(100, state.volume + 5)}`)),
        ArrowDown: !control && (() => send(`volume/${Math.max(0, state.volume - 5)}`)),
        m: () => send('mute'),
        l: () => send('loop')
    }[event.key.length === 1 ? event.key.toLowerCase() : event.key];
    if (!action || event.ctrlKey || event.altKey || event.metaKey) return;
    event.preventDefault();
    action();
};

onresize = draw;
await send('play/0');
refresh();
