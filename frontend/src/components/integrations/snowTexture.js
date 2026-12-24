// Shared grain for every pile of snow.
const TILE = 96;
let tile;

export const getGrainTile = () => {
    if (tile) return tile;
    tile = document.createElement("canvas");
    tile.width = tile.height = TILE;
    const ctx = tile.getContext("2d");
    ctx.fillStyle = "#e6eef8";
    ctx.fillRect(0, 0, TILE, TILE);
    // Bright crystals and small blue-grey shadows between them.
    const shades = ["#f0d3d3", "#ffffff", "#f6faff", "#d1d2d3"];
    for (let i = 0; i < TILE * TILE * 0.45; i++) {
        ctx.fillStyle = shades[Math.floor(Math.random() * shades.length)];
        const size = Math.random() < 0.85 ? 1 : 2;
        ctx.fillRect(Math.floor(Math.random() * TILE), Math.floor(Math.random() * TILE), size, size);
    }
    return tile;
};

export const GRAIN_SIZE = TILE;

// Stable pseudo-random value (0..1), so rough edges don't shimmer between repaints.
export const noise = (n) => {
    const v = Math.sin(n * 127.1) * 43758.5453;
    return v - Math.floor(v);
};
