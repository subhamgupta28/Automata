import React, {useEffect, useRef} from "react";
import {useNodes, ViewportPortal} from "@xyflow/react";

const MAX_DEPTH = 16;      // px, in flow coordinates
const FILL_SECONDS = 180;  // roughly how long a full cap takes to build up
const TICK_MS = 200;
const COLUMN = 6;          // px between height samples
const CORNER = 12;         // matches the cards' border radius
const HEADROOM = MAX_DEPTH + 4;

// Kept outside React so the snow survives node updates and page changes.
const snowByNode = new Map();

// Follows the card's rounded top corners.
const surface = (x, width) => {
    const edge = Math.max(0, Math.min(x, width - x));
    if (edge >= CORNER) return 0;
    return CORNER - Math.sqrt(CORNER ** 2 - (CORNER - edge) ** 2);
};

const getHeights = (id, count) => {
    const old = snowByNode.get(id);
    if (old?.length === count) return old;
    // Node was resized: stretch the existing snow to the new width.
    const next = Array.from({length: count}, (_, i) =>
        old ? old[Math.round(i * (old.length - 1) / (count - 1))] : 0);
    snowByNode.set(id, next);
    return next;
};

const deposit = (heights) => {
    const count = heights.length;
    const perColumn = MAX_DEPTH * TICK_MS / (FILL_SECONDS * 1000);
    let flakes = count * perColumn;
    while (flakes > 0) {
        if (Math.random() < flakes) {
            const i = Math.floor(Math.random() * count);
            for (const [offset, amount] of [[-2, 0.1], [-1, 0.2], [0, 0.4], [1, 0.2], [2, 0.1]]) {
                const j = i + offset;
                if (j < 0 || j >= count) continue;
                // Uneven limit gives soft drifts; snow thins out towards both ends.
                const taper = Math.min(1, Math.min(j, count - 1 - j) / 4 + 0.15);
                const limit = MAX_DEPTH * taper * (0.82 + 0.18 * Math.sin(j * 0.45 + count));
                heights[j] = Math.min(limit, heights[j] + amount);
            }
        }
        flakes -= 1;
    }
};

const toPath = (heights, width) => {
    const step = width / (heights.length - 1);
    const top = heights.map((h, i) => [i * step, HEADROOM + surface(i * step, width) - h]);
    let d = `M ${top[0][0]} ${top[0][1]}`;
    for (let i = 1; i < top.length; i++) {
        const [px, py] = top[i - 1];
        const [x, y] = top[i];
        d += ` Q ${px} ${py} ${(px + x) / 2} ${(py + y) / 2}`;
    }
    d += ` L ${width} ${top[top.length - 1][1]}`;
    // Back along the card edge, overlapping by 1px only where there is snow.
    for (let i = heights.length - 1; i >= 0; i--) {
        const x = i * step;
        d += ` L ${x} ${HEADROOM + surface(x, width) + Math.min(1, heights[i])}`;
    }
    return `${d} Z`;
};

const SnowCap = ({id, x, y, width}) => {
    const pathRef = useRef(null);

    useEffect(() => {
        const heights = getHeights(id, Math.max(8, Math.round(width / COLUMN)));
        const paint = () => pathRef.current?.setAttribute("d", toPath(heights, width));
        paint();
        const timer = setInterval(() => {
            deposit(heights);
            paint();
        }, TICK_MS);
        return () => clearInterval(timer);
    }, [id, width]);

    return (
        <svg
            aria-hidden="true"
            width={width}
            height={HEADROOM + CORNER + 2}
            style={{
                position: "absolute",
                left: 0,
                top: 0,
                transform: `translate(${x}px, ${y - HEADROOM}px)`,
                overflow: "visible",
                pointerEvents: "none",
                zIndex: 1001,
                filter: "drop-shadow(0 2px 2px rgba(120,160,210,0.45))",
            }}
        >
            <path ref={pathRef} fill="#eef5ff"/>
        </svg>
    );
};

// Render as a child of <ReactFlow>: caps then pan, zoom and drag along with the nodes.
const SnowCaps = () => {
    const nodes = useNodes();

    return (
        <ViewportPortal>
            {nodes.filter((n) => !n.hidden && n.measured?.width).map((n) => (
                <SnowCap key={n.id} id={n.id} x={n.position.x} y={n.position.y} width={n.measured.width}/>
            ))}
        </ViewportPortal>
    );
};

export default SnowCaps;
