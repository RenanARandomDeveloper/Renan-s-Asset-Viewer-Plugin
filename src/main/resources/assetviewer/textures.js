import {$, el, finder, fold, navigate} from './ui.js';

export function createTexturePanel(scene, draw) {
    const {labels} = scene;
    const [panel, search, grid, toggle] = ['panel', 'search', 'grid', 'toggle'].map($);
    const entries = new Map();
    const found = finder(search, $('groups'), $('empty'), () => entries.values(), labels.all);
    let current = null;

    search.placeholder = search.ariaLabel = labels.search;
    toggle.title = labels.textures;
    $('empty').textContent = labels.no_results;
    $('load').textContent = labels.texture;

    function select(entry) {
        current?.tile.removeAttribute('aria-current');
        current = entry;
        entry.tile.setAttribute('aria-current', 'true');
        entry.tile.scrollIntoView({block: 'nearest'});
        toggle.textContent = entry.skin.name;
        draw();
    }

    function add(skin) {
        const path = [skin.group, skin.name].filter(Boolean).join(' / ');
        const tile = el('button', {title: path},
            skin.texture == null ? el('i') : el('img', {
                loading: 'lazy',
                decoding: 'async',
                fetchPriority: 'low',
                alt: '',
                src: skin.texture + '.png'
            }),
            el('span', {textContent: skin.name.replaceAll('_', '_\u200B')}));
        const entry = {skin, tile, group: skin.group, text: fold(path)}, old = entries.get(path);
        tile.onclick = () => select(entry);
        if (old) old.tile.replaceWith(tile);
        else grid.append(tile);
        entries.set(path, entry);
        return entry;
    }

    function reveal(entry) {
        found.reset();
        select(entry);
    }

    const none = add({name: labels.no_texture, group: ''});
    const [first] = scene.skins.map(skin => add(skin));
    reveal(first?.skin.materials ? first : none);

    search.oninput = () => {
        found.filter();
        grid.scrollTop = 0;
    };
    navigate(search, grid, found, () => current, entry => select(entry),
        () => getComputedStyle(grid).gridTemplateColumns.split(' ').length);
    toggle.onclick = () => panel.hidden = !panel.hidden;

    let seen = 0;
    $('load').onclick = async () => {
        $('load').disabled = true;
        try {
            await fetch('load-texture');
            let state;
            do {
                await new Promise(resolve => setTimeout(resolve, 300));
                state = await (await fetch('loaded.json')).json();
            } while (state.choosing);
            if (state.skins.length > seen) {
                const added = state.skins.slice(seen).map(skin => add(skin));
                seen = state.skins.length;
                reveal(added.at(-1));
            }
        } finally {
            $('load').disabled = false;
        }
    };

    return {
        get skin() {
            return current.skin;
        }
    };
}
