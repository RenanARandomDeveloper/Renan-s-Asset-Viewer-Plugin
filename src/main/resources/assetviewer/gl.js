const VERTEX = `
uniform mat4 mvp, model;
layout(location = 0) in vec3 position;
layout(location = 1) in vec2 coords;
layout(location = 2) in vec3 shade;
out vec3 world;
out vec2 uv;
out vec3 tint;
void main() {
    vec4 placed = model * vec4(position, 1);
    world = placed.xyz;
    uv = coords;
    tint = shade;
    gl_Position = mvp * placed;
}`;

const FRAGMENT = `
precision highp float;
uniform sampler2D image;
uniform bool entity;
uniform float opacity;
in vec3 world;
in vec2 uv;
in vec3 tint;
out vec4 color;
void main() {
    color = texture(image, uv);
    if (color.a < 0.1) discard;
    color.rgb *= tint;
    color.a *= opacity;
    if (entity) {
        vec3 n = normalize(cross(dFdx(world), dFdy(world)));
        float diffuse = max(dot(n, normalize(vec3(0.2, 1.0, -0.7))), 0.0) + max(dot(n, normalize(vec3(-0.2, 1.0, 0.7))), 0.0);
        color.rgb *= min(1.0, diffuse * 0.6 + 0.4);
    }
}`;

export const STRIDE = 8;

export function createGL(canvas, draw) {
    const gl = canvas.getContext('webgl2');
    if (!gl) throw new Error('WebGL2 is not available');
    canvas.addEventListener('webglcontextlost', event => event.preventDefault());
    canvas.addEventListener('webglcontextrestored', () => location.reload());

    const program = gl.createProgram();
    for (const [type, source] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, FRAGMENT]]) {
        const shader = gl.createShader(type);
        gl.shaderSource(shader, '#version 300 es\n' + source);
        gl.compileShader(shader);
        gl.attachShader(program, shader);
    }
    gl.linkProgram(program);
    if (!gl.getProgramParameter(program, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(program));
    gl.useProgram(program);
    gl.enable(gl.DEPTH_TEST);
    gl.depthFunc(gl.LEQUAL);
    gl.enable(gl.BLEND);
    gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
    const [mvp, model, entity, opacity] = ['mvp', 'model', 'entity', 'opacity'].map(name => gl.getUniformLocation(program, name));

    function mesh(vertices) {
        const vao = gl.createVertexArray();
        gl.bindVertexArray(vao);
        gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
        gl.bufferData(gl.ARRAY_BUFFER, vertices, gl.STATIC_DRAW);
        for (const [index, size, offset] of [[0, 3, 0], [1, 2, 3], [2, 3, 5]]) {
            gl.enableVertexAttribArray(index);
            gl.vertexAttribPointer(index, size, gl.FLOAT, false, STRIDE * 4, offset * 4);
        }
        return vao;
    }

    function texture(...image) {
        const result = gl.createTexture();
        gl.bindTexture(gl.TEXTURE_2D, result);
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, ...image);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
        return result;
    }

    const pixels = (size, value) => texture(size, size, 0, gl.RGBA, gl.UNSIGNED_BYTE, new Uint8Array(
        Array.from({length: size * size}, (_, i) => {
            const c = value(i % size, i / size | 0);
            return [c, c, c, 255];
        }).flat()));
    const missing = pixels(16, (x, y) => (x + y) % 2 ? 150 : 200);
    const white = pixels(1, () => 255);

    const textures = new Map(), requests = new Map();

    function load(id) {
        if (!requests.has(id)) requests.set(id, fetch(id + '.png')
            .then(response => response.blob())
            .then(blob => createImageBitmap(blob, {premultiplyAlpha: 'none', colorSpaceConversion: 'none'}))
            .then(bitmap => {
                textures.set(id, texture(gl.RGBA, gl.UNSIGNED_BYTE, bitmap));
                bitmap.close();
                draw();
            })
            .catch(error => console.warn('Texture failed to load', error)));
        return requests.get(id);
    }

    function skinTexture(id) {
        if (id != null) load(id);
        return textures.get(id) ?? missing;
    }

    return {gl, mvp, model, entity, opacity, white, mesh, skinTexture, load};
}
