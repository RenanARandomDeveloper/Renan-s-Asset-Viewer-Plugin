import {$, el, fold} from './ui.js';

const stackSize = id => /(water|lava)$|bubble_column/.test(id) ? 0 : /_bed$/.test(id) ? 1 : /(sign|banner)$/.test(id) ? 16 : 64;

function stacks({id, count}) {
    const size = stackSize(id), rest = count % size;
    return size > 1 && count > size ? `${Math.floor(count / size)} × ${size}${rest ? ` + ${rest}` : ''}` : '';
}

export function createBlockPanel({blocks, labels}, draw) {
    const [search, list, summary, empty] = ['search', 'blocks', 'summary', 'empty'].map($);
    const selected = new Set();

    const rows = blocks.map((block, index) => el('button', {
            title: block.id,
            ariaPressed: false,
            onclick: () => select(index)
        },
        block.icon == null ? el('i') : el('img', {
            loading: 'lazy',
            decoding: 'async',
            fetchPriority: 'low',
            alt: '',
            src: block.icon + '.png'
        }),
        el('span', {}, block.name, el('small', {textContent: stacks(block)})),
        el('output', {textContent: block.count.toLocaleString()})));
    const texts = blocks.map(block => fold(`${block.name} ${block.id}`));

    function select(index) {
        if (!selected.delete(index)) selected.add(index);
        refresh();
    }

    function refresh() {
        rows.forEach((row, i) => row.ariaPressed = selected.has(i));
        draw();
    }

    list.append(...rows);
    for (const id of ['grid', 'groups', 'load']) $(id).hidden = true;
    list.hidden = summary.hidden = false;
    summary.textContent = labels.summary;
    empty.textContent = labels.no_blocks;
    empty.hidden = rows.length > 0;
    $('toggle').textContent = $('toggle').title = labels.blocks;
    search.value = '';
    search.placeholder = search.ariaLabel = labels.search_blocks;
    search.oninput = () => {
        const terms = fold(search.value).split(/\s+/);
        rows.forEach((row, i) => row.hidden = !terms.every(term => texts[i].includes(term)));
        empty.hidden = rows.some(row => !row.hidden);
        list.scrollTop = 0;
    };
    search.onkeydown = event => {
        const first = rows.findIndex(row => !row.hidden);
        if (event.key === 'Enter' && first >= 0) select(first);
    };
    addEventListener('keydown', event => {
        if (event.key === 'Escape' && selected.size) {
            selected.clear();
            refresh();
        }
    });

    return {selected};
}
