import {$, el, finder, fold, navigate} from './ui.js';

const catmullRom = (a, p0, p1, p2, p3) =>
    .5 * (2 * p1 + (p2 - p0) * a + (2 * p0 - 5 * p1 + 4 * p2 - p3) * a * a + (3 * p1 - p0 - 3 * p2 + p3) * a ** 3);

export function sample(keys, time) {
    const found = keys.findIndex(key => time <= key.time);
    const i = Math.max(0, (found < 0 ? keys.length : found) - 1), j = Math.min(keys.length - 1, i + 1);
    const alpha = i === j ? 0 : Math.min(1, Math.max(0, (time - keys[i].time) / (keys[j].time - keys[i].time)));
    const [k0, k1, k2, k3] = [keys[Math.max(0, i - 1)], keys[i], keys[j], keys[Math.min(keys.length - 1, j + 1)]];
    return [0, 1, 2].map(axis => keys[j].interpolation === 'CATMULLROM'
        ? catmullRom(alpha, k0.value[axis], k1.value[axis], k2.value[axis], k3.value[axis])
        : k1.value[axis] + (k2.value[axis] - k1.value[axis]) * alpha);
}

export function createPlayer(scene, draw) {
    const {bones, animations: clips, labels} = scene;
    let clip = null, playing = true, clock = 0, last = null, active = null;
    const [anim, pick, prev, next, play, seek, speed, menu, asearch, alist] =
        ['anim', 'pick', 'prev', 'next', 'play', 'seek', 'speed', 'menu', 'asearch', 'alist'].map($);
    const speeds = [1, 0.5, 0.25, 2];
    let rate = 0;

    anim.hidden = !bones.length;
    pick.disabled = prev.disabled = next.disabled = !clips.length;
    asearch.placeholder = asearch.ariaLabel = labels.search_animations;
    prev.title = labels.previous_animation;
    next.title = labels.next_animation;
    $('aempty').textContent = labels.no_animation_results;

    const entries = [null, ...clips].map((item, i) => {
        const name = item?.name ?? labels.no_animation, path = [item?.group, name].filter(Boolean).join(' / ');
        const tile = el('button', {title: path, role: 'option'}, el('b', {textContent: name}), el('small', {
            textContent: item ? `${item.group} \u00B7 ${+item.length.toFixed(2)}s${item.loop ? ' \u21BB' : ''}` : ''
        }));
        const entry = {clip: item, index: i - 1, group: item?.group ?? '', tile, text: fold(path)};
        tile.onclick = () => {
            choose(entry);
            menu.hidePopover();
        };
        return entry;
    });
    alist.append(...entries.map(entry => entry.tile));
    const found = finder(asearch, $('achips'), $('aempty'), () => entries, labels.all);

    const time = () => clip.loop && clip.length ? clock % clip.length : Math.min(clock, clip.length);
    const showPlay = () => {
        play.hidden = seek.hidden = speed.hidden = !clip;
        play.textContent = playing ? '\u23F8' : '\u25B6';
    };

    async function choose(entry) {
        active?.tile.removeAttribute('aria-current');
        active = entry;
        entry.tile.setAttribute('aria-current', 'true');
        pick.textContent = entry.tile.firstChild.textContent;
        pick.title = entry.tile.title;
        clip = null;
        clock = 0;
        last = null;
        playing = true;
        showPlay();
        draw();
        if (!entry.clip) return;
        try {
            entry.clip.channels ??= await (await fetch(`clip-${entry.index}.json`)).json();
        } catch (error) {
            return console.warn('Animation failed to load', error);
        }
        if (active !== entry) return;
        clip = entry.clip;
        showPlay();
        draw();
    }

    const step = direction => {
        const list = found.visible(), i = Math.max(list.indexOf(active), direction > 0 ? -1 : 0);
        if (list.length) choose(list[(i + direction + list.length) % list.length]);
    };
    prev.onclick = () => step(-1);
    next.onclick = () => step(1);

    play.onclick = () => {
        const finished = !clip.loop && clock >= clip.length;
        if (finished) clock = 0;
        playing = finished || !playing;
        last = null;
        showPlay();
        draw();
    };
    speed.title = labels.speed;
    speed.textContent = '1\u00D7';
    speed.onclick = () => {
        rate = (rate + 1) % speeds.length;
        speed.textContent = `${speeds[rate]}\u00D7`;
    };
    addEventListener('keydown', event => {
        if (event.code !== 'Space' || !clip || document.activeElement !== document.body) return;
        event.preventDefault();
        play.click();
    });
    seek.oninput = () => {
        playing = false;
        clock = seek.value * clip.length;
        showPlay();
        draw();
    };

    asearch.oninput = () => {
        found.filter();
        alist.scrollTop = 0;
    };
    navigate(asearch, alist, found, () => active, (entry, commit) => {
        choose(entry);
        if (commit) menu.hidePopover();
    }, () => 1);
    menu.onbeforetoggle = event => {
        if (event.newState !== 'open') return;
        const box = pick.getBoundingClientRect();
        Object.assign(menu.style, {
            top: `${box.bottom + 4}px`, left: `${Math.max(8, Math.min(box.left, innerWidth - 388))}px`,
            maxHeight: `${Math.min(480, innerHeight - box.bottom - 12)}px`
        });
    };
    menu.ontoggle = event => {
        if (event.newState !== 'open') return;
        asearch.focus();
        asearch.select();
        active.tile.scrollIntoView({block: 'center'});
    };

    const byName = new Map(bones.map((bone, i) => [bone.name, i]).reverse());

    found.filter();
    choose(entries[0]);
    if (!clips.length) pick.textContent = labels.no_animations_found;

    return {
        pose() {
            const deltas = {};
            if (clip) {
                const at = time();
                for (const {bone, target, keys} of clip.channels) {
                    const i = byName.get(bone);
                    if (i === undefined) continue;
                    const value = sample(keys, at), delta = deltas[i] ??= {};
                    delta[target] = delta[target]?.map((sum, axis) => sum + value[axis]) ?? value;
                }
            }
            return deltas;
        },
        tick(now) {
            if (clip && playing) {
                if (last !== null) clock += Math.min((now - last) / 1000, 0.1) * speeds[rate];
                if (clip.loop || clock < clip.length) draw();
                else {
                    playing = false;
                    showPlay();
                }
            }
            last = now;
            if (clip && !seek.matches(':active')) seek.value = time() / (clip.length || 1);
        }
    };
}
