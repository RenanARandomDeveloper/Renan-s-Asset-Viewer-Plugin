export const $ = id => document.getElementById(id);

export const fold = text => text.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase();

export const el = (tag, props, ...children) => {
    const node = Object.assign(document.createElement(tag), props);
    node.append(...children);
    return node;
};

export function loading(text) {
    const screen = $('loading');
    if (screen) screen.lastElementChild.textContent = text;
}

export const loaded = () => $('loading')?.remove();

export async function poll(url) {
    for (; ;) {
        const data = await (await fetch(url, {cache: 'no-store'})).json();
        if (!data.loading) return data;
        loading(data.loading);
        await new Promise(resolve => setTimeout(resolve, 50));
    }
}

export function finder(input, chips, empty, items, allLabel) {
    let group = null;
    const visible = () => [...items()].filter(entry => !entry.tile.hidden);

    function filter() {
        const terms = fold(input.value).split(/\s+/), counts = new Map([[null, 0]]);
        for (const entry of items()) {
            const matches = terms.every(term => entry.text.includes(term));
            if (entry.group) counts.set(entry.group, (counts.get(entry.group) ?? 0) + matches);
            counts.set(null, counts.get(null) + matches);
            entry.tile.hidden = !matches || (group !== null && entry.group !== group);
        }
        chips.replaceChildren(...[...counts].map(([name, count]) => el('button', {
            textContent: `${name ?? allLabel} ${count}`, ariaPressed: name === group,
            disabled: !count && name !== group, onclick: () => {
                group = name;
                filter();
            }
        })));
        empty.hidden = visible().length > 0;
    }

    return {
        filter, visible, reset() {
            input.value = '';
            group = null;
            filter();
        }
    };
}

export function navigate(input, list, found, active, select, columns) {
    input.onkeydown = event => {
        const first = found.visible()[0];
        if (!first || (event.key !== 'Enter' && event.key !== 'ArrowDown')) return;
        event.preventDefault();
        const target = event.key === 'Enter' || active().tile.hidden ? first : active();
        select(target, event.key === 'Enter');
        if (event.key === 'ArrowDown') target.tile.focus();
    };
    list.onkeydown = event => {
        if (event.key === 'Escape') input.focus();
        const step = {ArrowLeft: -1, ArrowRight: 1, ArrowUp: -columns(), ArrowDown: columns()}[event.key];
        if (!step) return;
        event.preventDefault();
        const items = found.visible(),
            next = items[items.findIndex(entry => entry.tile === document.activeElement) + step];
        if (next) {
            select(next, false);
            next.tile.focus();
        } else if (event.key === 'ArrowUp') input.focus();
    };
}

export function tooltips() {
    const tip = el('div', {id: 'tip', popover: 'manual', role: 'tooltip'});
    let target = null, timer = 0;

    const hide = () => {
        clearTimeout(timer);
        target = null;
        if (tip.matches(':popover-open')) tip.hidePopover();
    };
    const show = node => {
        if (node.title) {
            node.dataset.tip = node.title;
            node.removeAttribute('title');
        }
        if (!node.dataset.tip) return;
        tip.textContent = node.dataset.tip;
        tip.showPopover();
        const at = node.getBoundingClientRect(), box = tip.getBoundingClientRect(), gap = 6;
        const below = at.bottom + gap + box.height <= innerHeight;
        tip.style.left = `${Math.min(Math.max(at.left + (at.width - box.width) / 2, 4), innerWidth - box.width - 4)}px`;
        tip.style.top = `${below ? at.bottom + gap : Math.max(at.top - gap - box.height, 4)}px`;
    };

    document.body.append(tip);
    document.addEventListener('pointerover', event => {
        const node = event.target.closest?.('[title],[data-tip]');
        if (node === target) return;
        hide();
        if (!node) return;
        target = node;
        timer = setTimeout(show, 400, node);
    });
    document.documentElement.addEventListener('pointerleave', hide);
    for (const type of ['pointerdown', 'wheel', 'keydown']) document.addEventListener(type, hide, {
        capture: true,
        passive: true
    });
}

