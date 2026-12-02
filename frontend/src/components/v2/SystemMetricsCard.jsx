/**
 * SystemMetricsCard.jsx
 *
 * React Flow node ("systemMetricsNode") that shows live health metrics of a host running Automata:
 * CPU / memory / disk gauges, temperatures, short sparklines, NVMe health and network totals.
 *
 * Use it by creating a virtual device with the tag "SystemMetrics" and selecting one or more
 * devices of type "System" (the device registered by the backend SystemMetrics module).
 *
 *   data.value shape (same as the other card nodes):
 *     {
 *       deviceIds : string[]  — System device ids (one panel is rendered per device)
 *       name      : string    — node title (falls back to the device name)
 *       width     : number    — optional, node min width
 *       height    : number    — optional, node min height
 *     }
 *
 * Live values arrive every ~4s over the websocket (useDeviceLiveData). Values are formatted
 * strings from the backend ("12.34", "3h 20m", "1.2 GB"), so everything is parsed defensively and
 * every section hides itself when the host doesn't report that metric (not every board has a GPU/NVMe).
 */

import React, {memo, useEffect, useId, useMemo, useRef, useState} from "react";
import {Card} from "@mui/material";
import Box from "@mui/material/Box";
import Typography from "@mui/material/Typography";
import Tooltip from "@mui/material/Tooltip";

import {useCachedDevices} from "../../services/AppCacheContext.jsx";
import {useDeviceLiveData} from "../../services/DeviceDataProvider.jsx";
import {useAnimatedNumber} from "../../utils/Helper.jsx";
import {useCardGlowEffect} from "../../utils/useCardGlowEffect.jsx";
import {CustomModal} from "../home/CustomModal.jsx";
import "../../App.css";

// ─── constants ────────────────────────────────────────────────────────────────
const GOOD = "#ffffff";
const WARN = "#F59E0B";
const BAD = "#EF4444";
const MUTED = "#94A3B8";
const TRACK = "rgba(255,255,255,0.08)";

const HISTORY_MAX = 60;          // ~4 minutes at one push / 4s
const HISTORY_KEYS = ["cpuUsagePercent", "cpu_temp", "memoryUsagePercent"];
const STALE_MS = 15_000;         // no live message for this long => "stale"
const PANEL_WIDTH = 300;
const PANEL_HEIGHT = 360;

const TEMP_SENSORS = [
    {label: "CPU", key: "cpu_temp", warn: 65, hot: 80},
    {label: "GPU", key: "gpu_temp", warn: 65, hot: 80},
    {label: "NVMe", key: "nvme_temp", warn: 55, hot: 70},
    {label: "Board", key: "board_temp", warn: 55, hot: 70},
    // {label: "DDR", key: "ddr_temp", warn: 65, hot: 80},
];

// ─── pure helpers (exported for testing) ──────────────────────────────────────

/** Backend sends numbers as strings ("42.10"); returns null for anything that is not a finite number. */
export function parseNum(v) {
    if (v === null || v === undefined || v === "") return null;
    const n = typeof v === "number" ? v : parseFloat(v);
    return Number.isFinite(n) ? n : null;
}

export function usageColor(pct) {
    if (pct === null || pct === undefined) return MUTED;
    if (pct >= 90) return BAD;
    if (pct >= 70) return WARN;
    return GOOD;
}

export function tempColor(t, warn = 65, hot = 80) {
    if (t === null || t === undefined) return MUTED;
    if (t >= hot) return BAD;
    if (t >= warn) return WARN;
    return GOOD;
}

/** Appends a sample to the rolling history of `key`; ignores null samples; keeps the last HISTORY_MAX. */
export function pushSample(history, key, value, max = HISTORY_MAX) {
    if (value === null || value === undefined) return history;
    const next = [...(history[key] ?? []), value];
    return {...history, [key]: next.length > max ? next.slice(next.length - max) : next};
}

/** Human-readable list of things that need attention for the given metrics map. */
export function buildIssues(live = {}) {
    const issues = [];
    const cpu = parseNum(live.cpuUsagePercent);
    const mem = parseNum(live.memoryUsagePercent);
    const disk = parseNum(live.diskUsagePercent);
    if (cpu !== null && cpu >= 90) issues.push(`CPU ${cpu.toFixed(0)}%`);
    if (mem !== null && mem >= 90) issues.push(`Memory ${mem.toFixed(0)}%`);
    if (disk !== null && disk >= 90) issues.push(`Disk ${disk.toFixed(0)}%`);
    for (const s of TEMP_SENSORS) {
        const t = parseNum(live[s.key]);
        if (t !== null && t >= s.hot) issues.push(`${s.label} ${t.toFixed(0)}°C`);
    }
    if (live.nvme_warning && String(live.nvme_warning).toUpperCase() !== "OK") issues.push("NVMe warning");
    const media = parseNum(live.nvme_media_errors);
    if (media !== null && media > 0) issues.push(`${media} NVMe media errors`);
    return issues;
}

// ─── Ring gauge ───────────────────────────────────────────────────────────────
const RING = 36;
const STROKE = 7;
const R = (RING - STROKE) / 2;
const CIRC = 2 * Math.PI * R;

const RingGauge = memo(function RingGauge({label, value, sub}) {
    const animated = useAnimatedNumber(value ?? 0);
    const has = value !== null && value !== undefined;
    const color = usageColor(value);
    const pct = has ? Math.max(0, Math.min(100, animated)) : 0;

    return (
        <Box sx={{display: "flex", flexDirection: "column", alignItems: "center", minWidth: 0, flex: 1}}>
            <Box sx={{position: "relative", width: RING, height: RING}}>
                <svg width={RING} height={RING} viewBox={`0 0 ${RING} ${RING}`}
                     style={{transform: "rotate(-90deg)"}}>
                    <circle cx={RING / 2} cy={RING / 2} r={R} fill="none" stroke={TRACK} strokeWidth={STROKE}/>
                    <circle cx={RING / 2} cy={RING / 2} r={R} fill="none" stroke={color} strokeWidth={STROKE}
                            strokeLinecap="round"
                            strokeDasharray={CIRC}
                            strokeDashoffset={CIRC * (1 - pct / 100)}
                            style={{
                                transition: "stroke .4s ease",
                                filter: has ? `drop-shadow(0 0 4px ${color}66)` : "none"
                            }}/>
                </svg>
                <Box sx={{
                    position: "absolute", inset: 0, display: "flex", flexDirection: "column",
                    alignItems: "center", justifyContent: "center",
                }}>
                    <Typography sx={{fontSize: 16, fontWeight: 700, lineHeight: 1, color: has ? "#fff" : MUTED}}>
                        {has ? Math.round(animated) : "—"}
                        {has && <span style={{fontSize: 9, fontWeight: 400, color: MUTED}}>%</span>}
                    </Typography>
                </Box>
            </Box>
            <Typography sx={{fontSize: 11, fontWeight: 600, mt: 0.5}}>{label}</Typography>
            {sub && (
                <Typography noWrap sx={{fontSize: 9, color: "text.disabled", maxWidth: "100%"}}>{sub}</Typography>
            )}
        </Box>
    );
});

// ─── Sparkline ────────────────────────────────────────────────────────────────
const Spark = memo(function Spark({data = [], color, min, max}) {
    const gid = useId();
    if (data.length < 2) {
        return <Box sx={{height: 22, borderBottom: `1px dashed ${TRACK}`}}/>;
    }
    const lo = min ?? Math.min(...data);
    const hi = max ?? Math.max(...data);
    const range = hi - lo || 1;
    const W = 100, H = 22;
    const pts = data.map((v, i) => {
        const x = (i / (data.length - 1)) * W;
        const y = H - ((Math.min(Math.max(v, lo), hi) - lo) / range) * (H - 4) - 2;
        return `${x.toFixed(2)},${y.toFixed(2)}`;
    });
    return (
        <svg viewBox={`0 0 ${W} ${H}`} preserveAspectRatio="none" style={{width: "100%", height: 22, display: "block"}}>
            <defs>
                <linearGradient id={gid} x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor={color} stopOpacity="0.3"/>
                    <stop offset="100%" stopColor={color} stopOpacity="0.02"/>
                </linearGradient>
            </defs>
            <path d={`M${pts.join("L")}L${W},${H}L0,${H}Z`} fill={`url(#${gid})`}/>
            <path d={`M${pts.join("L")}`} fill="none" stroke={color} strokeWidth="1.5"
                  strokeLinecap="round" strokeLinejoin="round" vectorEffect="non-scaling-stroke"/>
        </svg>
    );
});

function TrendTile({label, value, unit, color, data, min, max}) {
    return (
        <Box sx={{
            flex: 1, minWidth: 0, px: 1, py: 0.5, borderRadius: "8px",
            background: "rgba(255,255,255,0.03)", border: "1px solid rgba(255,255,255,0.06)",
        }}>
            <Box sx={{display: "flex", justifyContent: "space-between", alignItems: "baseline"}}>
                <Typography sx={{fontSize: 11, color: "text.disabled"}}>{label}</Typography>
                <Typography sx={{fontSize: 13, fontWeight: 700, color}}>
                    {value === null ? "—" : value.toFixed(1)}
                    <span style={{fontSize: 10, fontWeight: 400, color: MUTED}}> {unit}</span>
                </Typography>
            </Box>
            <Spark data={data} color={color} min={min} max={max}/>
        </Box>
    );
}

// ─── Small chips ──────────────────────────────────────────────────────────────
function Chip({label, value, color = "#fff", tip}) {
    const body = (
        <Box sx={{
            textAlign: "center",
            px: 1,
            py: 0.4,
            borderRadius: "8px",
            minWidth: 52,
            background: "rgba(255,255,255,0.03)",
            border: `1px solid ${color === "#fff" ? "rgba(255,255,255,0.06)" : `${color}44`}`,
        }}>
            <Typography sx={{fontSize: 14, fontWeight: 700, lineHeight: 1.2, color}}>{value}</Typography>
            <Typography sx={{fontSize: 12, color: "text.disabled"}}>{label}</Typography>
        </Box>
    );
    return tip ? <Tooltip title={tip} arrow>{body}</Tooltip> : body;
}

// ─── One panel per System device ──────────────────────────────────────────────
const SystemPanel = memo(function SystemPanel({device, title, messages}) {
    const [live, setLive] = useState(() => ({...(device.lastData ?? {})}));
    const [hist, setHist] = useState(() => {
        // seed with last known values so sparklines/ring have something immediately
        let h = {};
        for (const k of HISTORY_KEYS) h = pushSample(h, k, parseNum(device.lastData?.[k]));
        return h;
    });
    const [isLive, setIsLive] = useState(false);
    const lastSeen = useRef(null);

    // live websocket pushes (~every 4s)
    useEffect(() => {
        const d = messages?.data;
        if (!d || typeof d !== "object" || Array.isArray(d) || messages.deviceId !== device.id) return;
        setLive(prev => ({...prev, ...d}));
        setHist(prev => HISTORY_KEYS.reduce((acc, k) => pushSample(acc, k, parseNum(d[k])), prev));
        lastSeen.current = Date.now();
        setIsLive(true);
    }, [messages, device.id]);

    // flip to "stale" if the pushes stop
    useEffect(() => {
        const t = setInterval(() => {
            setIsLive(lastSeen.current !== null && Date.now() - lastSeen.current < STALE_MS);
        }, 3000);
        return () => clearInterval(t);
    }, []);

    const cpu = parseNum(live.cpuUsagePercent);
    const mem = parseNum(live.memoryUsagePercent);
    const disk = parseNum(live.diskUsagePercent);
    const cpuTemp = parseNum(live.cpu_temp);
    const freq = parseNum(live.cpuFreq);

    const issues = useMemo(() => buildIssues(live), [live]);
    const temps = TEMP_SENSORS.map(s => ({...s, value: parseNum(live[s.key])})).filter(s => s.value !== null);

    const hasNvme = ["nvme_warning", "nvme_wear", "nvme_spare", "nvme_power_on_hours"].some(k => live[k] !== undefined);
    const nvmeOk = !live.nvme_warning || String(live.nvme_warning).toUpperCase() === "OK";
    const hasNet = live.netRxBytes !== undefined || live.netTxBytes !== undefined;

    const dot = isLive ? GOOD : MUTED;

    return (
        <Box sx={{
            flex: "1 1 0", minWidth: 0, p: "10px 14px", display: "flex", flexDirection: "column", gap: 1,
            overflow: "hidden",
        }}>
            {/* title row */}
            <Box sx={{display: "flex", alignItems: "center", gap: 0.75, minWidth: 0}}>
                <Tooltip title={isLive ? "Receiving live data" : "No recent live data — showing last known values"}
                         arrow>
                    <Box sx={{
                        width: 8, height: 8, borderRadius: "50%", background: dot, flexShrink: 0,
                        boxShadow: isLive ? `0 0 8px ${dot}` : "none",
                    }}/>
                </Tooltip>
                <Typography noWrap sx={{fontSize: 12, fontWeight: 700}}>{title}</Typography>
                <Box sx={{flex: 1}}/>
                {live.uptime && (
                    <Tooltip title="Uptime" arrow>
                        <Typography sx={{fontSize: 10, color: "text.secondary", whiteSpace: "nowrap"}}>
                            ⏱ {live.uptime}
                        </Typography>
                    </Tooltip>
                )}
            </Box>

            {issues.length > 0 && (
                <Typography sx={{
                    fontSize: 10, color: BAD, px: 1, py: 0.4, borderRadius: "6px",
                    background: "rgba(239,68,68,0.10)", border: "1px solid rgba(239,68,68,0.3)",
                }}>
                    ⚠ {issues.join(" · ")}
                </Typography>
            )}

            {/* gauges */}
            {/*<Box sx={{display: "flex", gap: 1}}>*/}
            {/*    <RingGauge label="CPU" value={cpu} sub={freq !== null ? `${freq.toFixed(0)} MHz` : undefined}/>*/}
            {/*    <RingGauge label="Memory" value={mem}*/}
            {/*               sub={live.usedMemory && live.totalMemory ? `${live.usedMemory} / ${live.totalMemory}` : undefined}/>*/}
            {/*    <RingGauge label="Disk" value={disk}*/}
            {/*               sub={live.diskUsed && live.diskTotal ? `${live.diskUsed} / ${live.diskTotal}` : undefined}/>*/}
            {/*</Box>*/}

            {/* trends */}
            <Box sx={{display: "flex", gap: 1}}>
                <TrendTile label="CPU load" value={cpu} unit="%" color={usageColor(cpu)}
                           data={hist.cpuUsagePercent} min={0} max={100}/>
                {cpuTemp !== null || (hist.cpu_temp?.length ?? 0) > 1 ? (
                    <TrendTile label="CPU temp" value={cpuTemp} unit="°C" color={tempColor(cpuTemp)}
                               data={hist.cpu_temp}/>
                ) : (
                    <TrendTile label="Memory" value={mem} unit="%" color={usageColor(mem)}
                               data={hist.memoryUsagePercent} min={0} max={100}/>
                )}
            </Box>

            {/* temperatures */}
            {temps.length > 0 && (
                <Box sx={{display: "flex", gap: 0.75, flexWrap: "wrap"}}>
                    {temps.map(s => (
                        <Chip key={s.key} label={`${s.label} temp`} value={`${s.value.toFixed(0)}°C`}
                              color={tempColor(s.value, s.warn, s.hot)}/>
                    ))}
                </Box>
            )}

            {/* NVMe health */}
            {/*{hasNvme && (*/}
            {/*    <Box sx={{display: "flex", gap: 0.75, flexWrap: "wrap"}}>*/}
            {/*        <Chip label="NVMe" value={nvmeOk ? "OK" : "WARN"} color={nvmeOk ? GOOD : BAD}/>*/}
            {/*        {parseNum(live.nvme_wear) !== null &&*/}
            {/*            <Chip label="wear" value={`${live.nvme_wear}%`}*/}
            {/*                  color={parseNum(live.nvme_wear) >= 80 ? BAD : parseNum(live.nvme_wear) >= 50 ? WARN : "#fff"}/>}*/}
            {/*        {parseNum(live.nvme_spare) !== null &&*/}
            {/*            <Chip label="spare" value={`${live.nvme_spare}%`}*/}
            {/*                  color={parseNum(live.nvme_spare) <= 10 ? BAD : "#fff"}/>}*/}
            {/*        {parseNum(live.nvme_power_on_hours) !== null &&*/}
            {/*            <Chip label="power-on" value={`${parseNum(live.nvme_power_on_hours).toLocaleString()}h`}/>}*/}
            {/*        {parseNum(live.nvme_unsafe_shutdowns) !== null &&*/}
            {/*            <Chip label="unsafe shutdowns" value={live.nvme_unsafe_shutdowns}*/}
            {/*                  tip="Power loss / hard shutdowns recorded by the drive"/>}*/}
            {/*    </Box>*/}
            {/*)}*/}

            {/* network */}
            {/*{hasNet && (*/}
            {/*    <Typography sx={{fontSize: 10, color: "text.secondary"}}>*/}
            {/*        ↓ {live.netRxBytes ?? "—"} <span style={{opacity: 0.4}}>·</span> ↑ {live.netTxBytes ?? "—"}*/}
            {/*        <span style={{opacity: 0.5}}> total since boot</span>*/}
            {/*    </Typography>*/}
            {/*)}*/}
        </Box>
    );
});

// ─── SystemMetricsCardNode (React Flow node) ──────────────────────────────────
export const SystemMetricsCardNode = React.memo(({id, data}) => {
    const {devices} = useCachedDevices();
    const {messages} = useDeviceLiveData();
    const {deviceIds = [], name, width, height} = data.value;

    const [isModalOpen, setIsModalOpen] = useState(false);
    const cardRef = useRef(null);
    useCardGlowEffect(cardRef, false);

    const deviceList = useMemo(() => {
        if (!devices) return [];
        const idSet = new Set(deviceIds);
        return devices.filter(d => idSet.has(d.id));
    }, [devices, deviceIds]);

    const minWidth = width || PANEL_WIDTH * Math.max(1, deviceList.length);
    const minHeight = height || PANEL_HEIGHT;

    return (
        <>
            <Card
                ref={cardRef}
                className="card-glow-container"
                variant="elevated"
                style={{
                    background: "transparent",
                    backgroundColor: "rgb(0 0 0 / 0%)",
                    minHeight,
                    height: "100%",
                    minWidth,
                    borderRadius: "12px",
                    // boxShadow: "rgb(30 30 30) 0px 0px 36px 6px inset",
                    backdropFilter: "blur(4px)",
                    border: "1.5px solid rgba(255,255,255,0.2)",
                    position: "relative",
                    overflow: "hidden",
                    display: "flex",
                    flexDirection: "column",
                }}
            >
                <div className="card-glow"/>

                {/*<Box sx={{*/}
                {/*    display: "flex", alignItems: "center", justifyContent: "space-between",*/}
                {/*    px: "15px", pt: "6px", flexShrink: 0,*/}
                {/*}}>*/}
                {/*    <Typography sx={{fontWeight: "bold", fontSize: "12px"}}>{name || "System"}</Typography>*/}
                {/*    <IconButton onClick={() => setIsModalOpen(true)} size="small">*/}
                {/*        <SettingsIcon style={{fontSize: 12}}/>*/}
                {/*    </IconButton>*/}
                {/*</Box>*/}

                <Box sx={{display: "flex", flex: 1, minHeight: 0, overflow: "hidden"}}>
                    {deviceList.length === 0 ? (
                        <Typography sx={{fontSize: 11, color: "text.disabled", p: 2}}>
                            No system device selected for this card.
                        </Typography>
                    ) : (
                        deviceList.map(device => (
                            <SystemPanel
                                key={device.id}
                                device={device}
                                title={deviceList.length > 1 ? device.name : (device.host || device.name)}
                                messages={messages}
                            />
                        ))
                    )}
                </Box>
            </Card>

            {isModalOpen && (
                <CustomModal
                    map={null}
                    isOpen={isModalOpen}
                    messages={messages}
                    onClose={() => setIsModalOpen(false)}
                    devices={deviceList}
                    virtualId={id}
                    version="v2"
                />
            )}
        </>
    );
});

export default SystemMetricsCardNode;
