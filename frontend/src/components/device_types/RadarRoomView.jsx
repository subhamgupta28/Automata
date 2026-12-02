import {Box} from "@mui/material";

// ─── Palette ───────────────────────────────────────────────────────────────────
const P = {
    bg: "transparent",
    border: "#30363D",
    muted: "#8B949E",
    zone: [
        {fill: "rgba(56,139,253,0.08)", stroke: "#388BFD", label: "#388BFD"},
        {fill: "rgba(63,185,80,0.08)", stroke: "#3FB950", label: "#3FB950"},
        {fill: "rgba(210,153,34,0.08)", stroke: "#D2991F", label: "#D2991F"},
    ],
    target: ["#F78166", "#79C0FF", "#D2A8FF"],
};

// ─── Defaults ─────────────────────────────────────────────────────────────────
const DEFAULT_ZONES = [
    {name: "Zone A", xMin: -180, xMax: 180, yMin: 35, yMax: 180},
    {name: "Zone B", xMin: -180, xMax: 180, yMin: 185, yMax: 320},
    {name: "Zone C", xMin: -180, xMax: 180, yMin: 325, yMax: 480},
];

const SVG_W = 160;   // drawing width in px; height follows from the zones' aspect ratio
const PAD_PX = 4;    // breathing room around the zones

// ─── View: crop the drawing to the zones (no unused room space) ───────────────
function makeView(zones, svgW, padPx) {
    const minX = Math.min(...zones.map(z => z.xMin));
    const maxX = Math.max(...zones.map(z => z.xMax));
    const minY = Math.min(...zones.map(z => z.yMin));
    const maxY = Math.max(...zones.map(z => z.yMax));
    const scale = (svgW - 2 * padPx) / (maxX - minX);          // uniform scale, so zones aren't distorted
    const svgH = Math.round((maxY - minY) * scale + 2 * padPx);
    return {minX, minY, scale, padPx, svgW, svgH};
}

const VIEW = makeView(DEFAULT_ZONES, SVG_W, PAD_PX);

// ─── Coordinate transform (sensor-relative cm -> svg px) ──────────────────────
function toSVG(x_cm, y_cm, view) {
    return {
        px: view.padPx + (x_cm - view.minX) * view.scale,
        py: view.svgH - view.padPx - (y_cm - view.minY) * view.scale,
    };
}

const clamp = (v, lo, hi) => Math.min(Math.max(v, lo), hi);

// ─── Zone rect ────────────────────────────────────────────────────────────────
function ZoneRect({zone, zoneIdx, view, occupied}) {
    const tl = toSVG(zone.xMin, zone.yMax, view);
    const br = toSVG(zone.xMax, zone.yMin, view);
    const w = br.px - tl.px;
    const h = br.py - tl.py;
    const c = P.zone[zoneIdx];
    return (
        <g>
            <rect
                x={tl.px} y={tl.py} width={w} height={h}
                fill={occupied ? c.stroke + "22" : c.fill}
                stroke={c.stroke} strokeWidth={occupied ? 1.5 : 0.75}
                strokeDasharray={occupied ? "0" : "4 3"} rx={2}
                style={{transition: "all 0.35s ease"}}
            />
            <text x={tl.px + w / 2} y={tl.py + 13} textAnchor="middle"
                  fontSize="9" fill={c.label} fontFamily="monospace" fontWeight="600" opacity={0.85}>
                {zone.name}
            </text>
            {occupied && (
                <text x={tl.px + w / 2} y={tl.py + 24} textAnchor="middle"
                      fontSize="7.5" fill={c.label} fontFamily="monospace" opacity={0.65}>
                    ● OCC
                </text>
            )}
        </g>
    );
}

// ─── Target dot ───────────────────────────────────────────────────────────────
function TargetDot({target, idx, view}) {
    if (!target.occupied) return null;
    const raw = toSVG(target.x, target.y, view);
    // keep the dot and its labels inside the drawing even if the radar reports a point outside the zones
    const px = clamp(raw.px, 10, view.svgW - 10);
    const py = clamp(raw.py, 16, view.svgH - 16);
    const col = P.target[idx];
    return (
        <g>
            <circle cx={px} cy={py} r={14} fill={col + "18"} stroke={col + "44"} strokeWidth={1}>
                <animate attributeName="r" values="9;16;9" dur="2.2s" repeatCount="indefinite"/>
                <animate attributeName="opacity" values="0.5;0;0.5" dur="2.2s" repeatCount="indefinite"/>
            </circle>
            <circle cx={px} cy={py} r={5} fill={col} stroke={P.bg} strokeWidth={1.5}/>
            <text x={px} y={py - 9} textAnchor="middle" fontSize="8.5" fill={col}
                  fontFamily="monospace" fontWeight="700">T{target.id}</text>
            {target.zone && target.zone !== "None" && (
                <text x={px} y={py + 16} textAnchor="middle" fontSize="7" fill={P.muted} fontFamily="monospace">
                    {target.zone}
                </text>
            )}
        </g>
    );
}

// ─── Main ─────────────────────────────────────────────────────────────────────
export default function RadarRoomView({sensorData}) {
    const targets = (sensorData?.targets ?? []).map(t => ({
        id: t.id, occupied: !!t.occupied,
        x: t.x ?? 0, y: t.y ?? 0,
        distance: t.distance ?? 0, angle: t.angle ?? 0,
        speed: t.speed ?? 0, zone: t.zone ?? "None",
    }));
    while (targets.length < 3) targets.push({
        id: targets.length + 1,
        occupied: false,
        x: 0,
        y: 0,
        distance: 0,
        angle: 0,
        speed: 0,
        zone: "None"
    });

    const zoneOccupied = [
        !!sensorData?.zoneA_occupied,
        !!sensorData?.zoneB_occupied,
        !!sensorData?.zoneC_occupied,
    ];

    return (
        <Box sx={{
            border: `1px solid ${P.border}`,
            borderRadius: "8px",
            overflow: "hidden",
            display: "inline-block",
            lineHeight: 0,
            fontFamily: "monospace",
        }}>
            <svg width={VIEW.svgW} height={VIEW.svgH} style={{display: "block"}}>
                {DEFAULT_ZONES.map((z, i) => (
                    <ZoneRect key={i} zone={z} zoneIdx={i} view={VIEW} occupied={zoneOccupied[i]}/>
                ))}
                {targets.map((t, i) => (
                    <TargetDot key={t.id} target={t} idx={i} view={VIEW}/>
                ))}
            </svg>
        </Box>
    );
}
