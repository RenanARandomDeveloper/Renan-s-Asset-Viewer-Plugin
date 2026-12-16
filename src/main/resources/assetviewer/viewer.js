import {$, el, loaded, poll, tooltips} from './ui.js';
import {createGL, STRIDE} from './gl.js';
import {createPlayer} from './animations.js';
import {createTexturePanel} from './textures.js';
import {createBlockPanel} from './blocks.js';

const canvas = document.querySelector('canvas'), info = document.querySelector('p');
const FOV = 35 * Math.PI / 180, DEGREES = 180 / Math.PI;
const IDENTITY = new DOMMatrix().toFloat32Array();
const ENTITY = new DOMMatrix().scale(-1 / 16, -1 / 16, 1 / 16).translate(0, -24, 0);

tooltips();

async function main() {
    const {gl, mvp, model, entity, opacity, white, mesh, skinTexture, load} = createGL(canvas, draw);
    const scene = await poll('scene.json');
    const vertices = new Float32Array(await (await fetch('geometry.bin')).arrayBuffer());
    const bones = scene.bones;
    info.textContent = scene.labels.hint;

    let camera, drag, pending = false;
    let ortho = false, spin = false, grid = true, spunAt = null;

    function draw() {
        if (!pending) pending = !!requestAnimationFrame(render);
    }

    function boneMatrices(deltas = {}) {
        const result = [];
        bones.forEach((bone, i) => {
            const delta = deltas[i] ?? {};
            const [x, y, z] = bone.offset.map((value, axis) => value + (delta.position?.[axis] ?? 0));
            const [rx, ry, rz] = bone.rotation.map((value, axis) => (value + (delta.rotation?.[axis] ?? 0)) * DEGREES);
            const [sx, sy, sz] = (delta.scale ?? [0, 0, 0]).map(value => 1 + value);
            result[i] = (bone.parent < 0 ? ENTITY : result[bone.parent]).translate(x, y, z).rotate(rx, ry, rz).scale(sx, sy, sz);
        });
        return result;
    }

    const min = [Infinity, Infinity, Infinity], max = [-Infinity, -Infinity, -Infinity];
    const rest = boneMatrices();
    for (const {bone, first, count} of scene.parts) {
        const matrix = bone < 0 ? null : rest[bone];
        for (let i = first * STRIDE, end = i + count * STRIDE; i < end; i += STRIDE) {
            let x = vertices[i], y = vertices[i + 1], z = vertices[i + 2];
            if (matrix) ({x, y, z} = matrix.transformPoint({x, y, z}));
            if (x < min[0]) min[0] = x;
            if (x > max[0]) max[0] = x;
            if (y < min[1]) min[1] = y;
            if (y > max[1]) max[1] = y;
            if (z < min[2]) min[2] = z;
            if (z > max[2]) max[2] = z;
        }
    }
    const center = min.map((value, i) => (value + max[i]) / 2);
    const radius = Math.hypot(...max.map((value, i) => value - min[i])) / 2 || 1;

    const geometry = mesh(vertices);
    if (scene.block) gl.enable(gl.CULL_FACE);

    const shift = scene.block ? 0 : 0.5, ground = Math.min(0, min[1]) - 0.002, lines = [];
    const [x0, , z0] = min.map(value => Math.floor(value - shift) + shift - 1);
    const [x1, , z1] = max.map(value => Math.ceil(value - shift) + shift + 1);
    const line = (ax, az, bx, bz) => lines.push(ax, ground, az, 0, 0, .43, .43, .43, bx, ground, bz, 0, 0, .43, .43, .43);
    for (let x = x0; x <= x1; x++) line(x, z0, x, z1);
    for (let z = z0; z <= z1; z++) line(x0, z, x1, z);
    const floor = mesh(new Float32Array(lines));

    const player = createPlayer(scene, draw), textures = createTexturePanel(scene, draw);
    const blocks = scene.blocks && createBlockPanel(scene, draw);
    const reset = () => camera = {yaw: 150, pitch: 25, distance: radius / Math.sin(FOV / 2) * 1.1, target: [...center]};

    function render(now) {
        pending = false;
        player.tick(now);
        if (spin) {
            if (!drag && spunAt !== null) camera.yaw += Math.min(now - spunAt, 100) * 0.03;
            spunAt = now;
            draw();
        }

        const width = Math.round(canvas.clientWidth * devicePixelRatio),
            height = Math.round(canvas.clientHeight * devicePixelRatio);
        if (!width || !height) return;
        if (canvas.width !== width || canvas.height !== height) Object.assign(canvas, {width, height});
        gl.viewport(0, 0, width, height);
        gl.clear(gl.COLOR_BUFFER_BIT | gl.DEPTH_BUFFER_BIT);

        const f = 1 / Math.tan(FOV / 2), near = camera.distance / 100, far = camera.distance + radius * 20;
        const half = camera.distance * Math.tan(FOV / 2), depth = camera.distance + radius * 20;
        const projection = ortho
            ? new DOMMatrix([height / width / half, 0, 0, 0, 0, 1 / half, 0, 0, 0, 0, -1 / depth, 0, 0, 0, 0, 1])
            : new DOMMatrix([f * height / width, 0, 0, 0, 0, f, 0, 0,
                0, 0, (far + near) / (near - far), -1, 0, 0, 2 * far * near / (near - far), 0]);
        const view = new DOMMatrix().translate(0, 0, -camera.distance)
            .rotateAxisAngle(1, 0, 0, camera.pitch).rotateAxisAngle(0, 1, 0, camera.yaw)
            .translate(...camera.target.map(value => -value));
        gl.uniformMatrix4fv(mvp, false, projection.multiply(view).toFloat32Array());

        gl.uniformMatrix4fv(model, false, IDENTITY);
        gl.uniform1i(entity, 0);
        gl.uniform1f(opacity, 1);
        gl.bindTexture(gl.TEXTURE_2D, white);
        gl.bindVertexArray(floor);
        if (grid) gl.drawArrays(gl.LINES, 0, lines.length / STRIDE);

        gl.uniform1i(entity, scene.lit);
        gl.bindVertexArray(geometry);
        const {texture: single, materials} = textures.skin;
        const matrices = boneMatrices(player.pose()).map(matrix => matrix.toFloat32Array());
        const paint = part => {
            gl.uniformMatrix4fv(model, false, part.bone < 0 ? IDENTITY : matrices[part.bone]);
            gl.bindTexture(gl.TEXTURE_2D, skinTexture(materials ? materials[part.material] : single));
            gl.drawArrays(gl.TRIANGLES, part.first, part.count);
        };
        const chosen = blocks?.selected, faded = [];
        for (const part of scene.parts) {
            if (!chosen?.size || chosen.has(part.block)) paint(part);
            else faded.push(part);
        }
        gl.uniform1f(opacity, 0.08);
        gl.depthMask(false);
        faded.forEach(paint);
        gl.depthMask(true);
    }

    canvas.oncontextmenu = event => event.preventDefault();
    canvas.onpointerdown = event => {
        canvas.setPointerCapture(event.pointerId);
        drag = {x: event.clientX, y: event.clientY, pan: event.button !== 0 || event.shiftKey};
    };
    canvas.onpointerup = canvas.onlostpointercapture = () => drag = null;
    canvas.onpointermove = event => {
        if (!drag) return;
        const dx = event.clientX - drag.x, dy = event.clientY - drag.y;
        Object.assign(drag, {x: event.clientX, y: event.clientY});
        if (drag.pan) {
            const scale = 2 * camera.distance * Math.tan(FOV / 2) / canvas.clientHeight;
            const move = new DOMMatrix().rotateAxisAngle(0, 1, 0, -camera.yaw).rotateAxisAngle(1, 0, 0, -camera.pitch)
                .transformPoint({x: -dx * scale, y: dy * scale, z: 0, w: 0});
            camera.target = [camera.target[0] + move.x, camera.target[1] + move.y, camera.target[2] + move.z];
        } else {
            camera.yaw += dx / 2;
            camera.pitch = Math.max(-90, Math.min(90, camera.pitch + dy / 2));
        }
        draw();
    };
    canvas.addEventListener('wheel', event => {
        event.preventDefault();
        camera.distance = Math.max(radius / 5, Math.min(radius * 20, camera.distance * Math.exp(event.deltaY / 1000)));
        draw();
    }, {passive: false});
    canvas.ondblclick = () => {
        reset();
        draw();
    };

    const look = (yaw, pitch) => Object.assign(camera, {yaw, pitch, target: [...center]});
    const toggles = {
        ortho: () => ortho = !ortho,
        grid: () => grid = !grid,
        rotate: () => (spunAt = null, spin = !spin)
    };
    const tools = [['view_front', '1', () => look(180, 0)], ['view_side', '2', () => look(90, 0)],
        ['view_top', '3', () => look(180, 90)], ['view_reset', '0', reset], ['ortho', 'o'], ['rotate', 'r'], ['grid', 'g']];
    const keys = new Map(tools.map(([name, key, view]) => {
        const button = el('button', {
            textContent: scene.labels[name],
            title: `${scene.labels[name]} (${key.toUpperCase()})`
        });
        if (!view) button.ariaPressed = name === 'grid';
        button.onclick = () => {
            if (view) view();
            else button.ariaPressed = toggles[name]();
            draw();
        };
        $('tools').append(button);
        return [key, button];
    }));
    addEventListener('keydown', event => {
        if (event.ctrlKey || event.metaKey || event.altKey || document.activeElement.tagName === 'INPUT') return;
        keys.get(event.key.toLowerCase())?.click();
    });

    if (!scene.blocks) {
        const size = max.map((value, i) => +((value - min[i]) * 16).toFixed(2));
        $('size').textContent = `${size.join(' \u00D7 ')} px \u00B7 ${(vertices.length / STRIDE / 3).toLocaleString()} ${scene.labels.triangles}`;
    }

    addEventListener('keydown', event => {
        const find = (event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'f';
        if (!find && (event.key !== '/' || document.activeElement.tagName === 'INPUT')) return;
        event.preventDefault();
        const menuOpen = $('menu').matches(':popover-open');
        if (!menuOpen) $('panel').hidden = false;
        const box = $(menuOpen ? 'asearch' : 'search');
        box.focus();
        box.select();
    });

    reset();
    new ResizeObserver(draw).observe(canvas);

    const {texture, materials} = textures.skin;
    await Promise.all(Object.values(materials ?? [texture]).filter(id => id != null).map(load));
    draw();
    requestAnimationFrame(loaded);
}

main().catch(error => {
    loaded();
    info.textContent = error.message;
});
