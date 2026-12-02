import React, {useEffect, useRef} from "react";
import {Box, Card, Typography} from "@mui/material";
import BoltIcon from "@mui/icons-material/Bolt";

/**
 * LiquidLevelCard
 * Battery-style card: header, liquid tank, stats. The tank has its own space,
 * so 0-100% always maps to the full visible height of the liquid.
 *
 * Props:
 *  - width, height   card size in px (default 140 x 210)
 *  - level           (0-100) liquid level
 *  - threshold       (0-100) at or below this level the liquid turns red
 *  - title           device name
 *  - subtitleTop     status: "CHARGING" | "DISCHARGING" | "FULL"
 *  - subtitleBottom  short live reading shown under the percentage
 *  - totalWh, usedWh optional stats
 *  - FooterComp      optional node rendered at the bottom
 */

// [light, mid, deep]
const TONES = {
    normal: {light: [234, 234, 220], mid: [184, 184, 170], deep: [90, 95, 80]},
    charging: {light: [125, 190, 255], mid: [47, 124, 240], deep: [22, 62, 150]},
    critical: {light: [255, 138, 128], mid: [230, 57, 57], deep: [122, 18, 24]},
};

const rgba = (c, a = 1) => `rgba(${c[0] | 0},${c[1] | 0},${c[2] | 0},${a})`;
const blend = (a, b, t) => a.map((v, i) => v + (b[i] - v) * t);

function formatStat(v) {
    if (v === null || v === undefined || v === "") return "—";
    const n = Number(v);
    if (!Number.isFinite(n)) return String(v);
    if (Math.abs(n) >= 10000) return `${(n / 1000).toFixed(1)}k`;
    return String(Math.round(n * 10) / 10);
}

// ─── Liquid canvas ────────────────────────────────────────────────────────────

function LiquidCanvas({level, tone, charging}) {
    const canvasRef = useRef(null);
    const targetRef = useRef({level, tone, charging});
    targetRef.current = {level, tone, charging};

    useEffect(() => {
        const canvas = canvasRef.current;
        const ctx = canvas.getContext("2d");
        const reduceMotion = window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;

        let w = 0, h = 0, raf;
        const resize = () => {
            const dpr = Math.min(window.devicePixelRatio || 1, 3);
            w = canvas.clientWidth;
            h = canvas.clientHeight;
            canvas.width = Math.round(w * dpr);
            canvas.height = Math.round(h * dpr);
            ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
        };
        resize();
        const observer = new ResizeObserver(resize);
        observer.observe(canvas);

        const start = TONES[targetRef.current.tone];
        const sim = {
            level: targetRef.current.level,
            slosh: 0,
            t: 0,
            colors: {light: [...start.light], mid: [...start.mid], deep: [...start.deep]},
            bubbles: Array.from({length: 10}, () => ({
                x: Math.random(), // 0-1 of width
                y: Math.random(), // 0-1 of liquid depth, 0 = bottom
                r: 0.8 + Math.random() * 1.6,
                v: 0.18 + Math.random() * 0.3,
                phase: Math.random() * 6.28,
            })),
        };

        let last = performance.now();

        const frame = (now) => {
            const dt = Math.min(0.05, (now - last) / 1000);
            last = now;
            const target = targetRef.current;

            // ease level and colour toward their targets
            const step = (target.level - sim.level) * Math.min(1, dt * 3);
            sim.level += step;
            sim.slosh = Math.min(3, sim.slosh + Math.abs(step) * 0.3) * Math.pow(0.3, dt);
            Object.keys(sim.colors).forEach((key) => {
                sim.colors[key] = blend(sim.colors[key], TONES[target.tone][key], Math.min(1, dt * 4));
            });
            if (!reduceMotion) sim.t += dt * (target.charging ? 1.5 : 1);

            ctx.clearRect(0, 0, w, h);

            if (sim.level > 0.2) {
                const {light, mid, deep} = sim.colors;
                const base = h - (sim.level / 100) * h;
                // waves flatten near empty and full, so they never clip
                const amp = Math.max(0, Math.min(2.2 + sim.slosh, base, h - base));
                const k = (Math.PI * 2) / Math.max(w, 1);

                // always within [-amp, +amp], averaging to the true level
                const waveY = (x, speed, phase) =>
                    base +
                    amp * (0.75 * Math.sin(x * k * 1.15 + sim.t * speed + phase) +
                        0.25 * Math.sin(x * k * 2.4 - sim.t * speed * 1.4 + phase * 2));

                const tracePath = (speed, phase) => {
                    ctx.beginPath();
                    ctx.moveTo(0, waveY(0, speed, phase));
                    for (let x = 2; x < w; x += 2) ctx.lineTo(x, waveY(x, speed, phase));
                    ctx.lineTo(w, waveY(w, speed, phase));
                };
                const closePath = () => {
                    ctx.lineTo(w, h);
                    ctx.lineTo(0, h);
                    ctx.closePath();
                };

                // back wave
                tracePath(-1.3, 2.4);
                closePath();
                ctx.fillStyle = rgba(light, 0.3);
                ctx.fill();

                // front body
                const body = ctx.createLinearGradient(0, base, 0, h);
                body.addColorStop(0, rgba(mid, 0.95));
                body.addColorStop(1, rgba(deep, 0.95));
                tracePath(1.8, 0);
                closePath();
                ctx.fillStyle = body;
                ctx.fill();

                // bubbles, only while charging
                if (target.charging && !reduceMotion) {
                    ctx.save();
                    ctx.clip();
                    sim.bubbles.forEach((b) => {
                        b.y = (b.y + b.v * dt) % 1;
                        const x = b.x * w + Math.sin(sim.t * 2 + b.phase) * 2;
                        const y = h - b.y * (h - base);
                        ctx.beginPath();
                        ctx.arc(x, y, b.r, 0, Math.PI * 2);
                        ctx.fillStyle = `rgba(255,255,255,${0.45 * (1 - b.y)})`;
                        ctx.fill();
                    });
                    ctx.restore();
                }

                // surface line
                tracePath(1.8, 0);
                ctx.lineWidth = 1.5;
                ctx.strokeStyle = rgba(light, 0.95);
                ctx.shadowColor = rgba(light, 0.8);
                ctx.shadowBlur = 8;
                ctx.stroke();
                ctx.shadowBlur = 0;
            }

            raf = requestAnimationFrame(frame);
        };

        raf = requestAnimationFrame(frame);
        return () => {
            cancelAnimationFrame(raf);
            observer.disconnect();
        };
    }, []);

    return (
        <canvas
            ref={canvasRef}
            style={{position: "absolute", inset: 0, width: "100%", height: "100%", display: "block"}}
        />
    );
}

// ─── Card ─────────────────────────────────────────────────────────────────────

export default function LiquidLevelCard({
                                            width = 140,
                                            height = 210,
                                            level = 50,
                                            threshold = 20,
                                            title = "",
                                            subtitleTop = "",
                                            subtitleBottom = "",
                                            totalWh,
                                            usedWh,
                                            FooterComp,
                                        }) {
    const value = Math.min(100, Math.max(0, Number(level) || 0));
    const charging = subtitleTop === "CHARGING";
    const critical = !charging && value <= threshold;
    const tone = charging ? "charging" : critical ? "critical" : "normal";
    const accent = rgba(TONES[tone].light);
    const statusText = subtitleTop
        ? subtitleTop.charAt(0) + subtitleTop.slice(1).toLowerCase()
        : "";

    const stats = [
        {label: "Total Wh", value: totalWh},
        {label: "Used Wh", value: usedWh},
    ].filter((s) => s.value !== undefined && s.value !== null && s.value !== "");

    return (
        <Card
            elevation={0}
            sx={{
                width,
                height,
                boxSizing: "border-box",
                display: "flex",
                flexDirection: "column",
                gap: "5px",
                p: "6px",
                borderRadius: "12px",
                color: "#fff",
                backgroundImage: "none",
                backgroundColor: "transparent",
                border: "1.5px solid",
                borderColor: critical ? "rgba(255,90,90,0.45)" : "rgba(255,255,255,0.2)",
                transition: "border-color .4s",
            }}
        >
            {/* Header */}
            <Box sx={{textAlign: "center", minWidth: 0, flexShrink: 0}}>
                <Typography noWrap title={title} sx={{fontSize: 11, fontWeight: 600, lineHeight: 1.3}}>
                    {title}
                </Typography>
                {statusText && (
                    <Box sx={{display: "flex", alignItems: "center", justifyContent: "center", gap: "4px"}}>
                        <Box sx={{width: 5, height: 5, borderRadius: "50%", backgroundColor: accent}}/>
                        <Typography sx={{fontSize: 9, lineHeight: 1.4, color: accent}}>{statusText}</Typography>
                    </Box>
                )}
            </Box>

            {/* Battery terminal + tank */}
            <Box sx={{flex: 1, minHeight: 0, display: "flex", flexDirection: "column", alignItems: "center"}}>
                <Box sx={{
                    width: 30,
                    height: 4,
                    borderRadius: "3px 3px 0 0",
                    backgroundColor: "rgba(255,255,255,0.22)"
                }}/>
                <Box
                    role="meter"
                    aria-label={title || "Battery level"}
                    aria-valuemin={0}
                    aria-valuemax={100}
                    aria-valuenow={Math.round(value)}
                    sx={{
                        flex: 1,
                        alignSelf: "stretch",
                        minHeight: 0,
                        p: "3px",
                        borderRadius: "12px",
                        border: "1.5px solid rgba(255,255,255,0.2)",
                    }}
                >
                    <Box sx={{
                        position: "relative",
                        height: "100%",
                        overflow: "hidden",
                        borderRadius: "8px",
                        backgroundColor: "transparent",
                        // bgcolor: "rgba(0,0,0,0.45)",
                        // forces rounded clipping of the canvas in Safari
                        isolation: "isolate",
                    }}>
                        <LiquidCanvas level={value} tone={tone} charging={charging}/>

                        {/* Scale marks at 25 / 50 / 75 % */}
                        {[25, 50, 75].map((mark) => (
                            <Box key={mark} sx={{
                                position: "absolute", right: 0, bottom: `${mark}%`,
                                width: 7, height: "1px", backgroundColor: "rgba(255,255,255,0.35)",
                            }}/>
                        ))}

                        {/* Glass reflection */}
                        <Box sx={{
                            position: "absolute", top: 4, bottom: 4, left: 5, width: 6, borderRadius: 3,
                            background: "linear-gradient(180deg, rgba(255,255,255,.18), rgba(255,255,255,.03))",
                        }}/>

                        {/* Reading */}
                        <Box sx={{
                            position: "absolute", inset: 0, display: "flex", flexDirection: "column",
                            alignItems: "center", justifyContent: "center",
                            textShadow: "0 1px 6px rgba(0,0,0,.75)",
                        }}>
                            <Box sx={{display: "flex", alignItems: "center"}}>
                                {charging && <BoltIcon sx={{fontSize: 18, mr: "1px"}}/>}
                                <Typography sx={{
                                    fontSize: 26, fontWeight: 700, lineHeight: 1,
                                    fontVariantNumeric: "tabular-nums",
                                }}>
                                    {Math.round(value)}
                                    <Box component="span" sx={{fontSize: 13, fontWeight: 500, ml: "1px"}}>%</Box>
                                </Typography>
                            </Box>
                            {subtitleBottom && (
                                <Typography noWrap sx={{fontSize: 9, mt: "4px", opacity: 0.9}}>
                                    {subtitleBottom}
                                </Typography>
                            )}
                        </Box>
                    </Box>
                </Box>
            </Box>

            {/* Stats */}
            {stats.length > 0 && (
                <Box sx={{display: "flex", flexShrink: 0}}>
                    {stats.map((s, i) => (
                        <Box key={s.label} sx={{
                            flex: 1, minWidth: 0, textAlign: "center",
                            borderLeft: i ? "1px solid rgba(255,255,255,0.1)" : "none",
                        }}>
                            <Typography noWrap sx={{fontSize: 11, fontWeight: 600, lineHeight: 1.2}}>
                                {formatStat(s.value)}
                            </Typography>
                            <Typography sx={{fontSize: 8, lineHeight: 1.2, color: "rgba(255,255,255,0.5)"}}>
                                {s.label}
                            </Typography>
                        </Box>
                    ))}
                </Box>
            )}

            {FooterComp && (
                <Box sx={{
                    flexShrink: 0, display: "flex", flexDirection: "column", alignItems: "center",
                    pt: "4px", borderTop: "1px solid rgba(255,255,255,0.08)",
                    // keeps the label and value on one line in narrow cards
                    "& .MuiTypography-root": {fontSize: 10, lineHeight: 1.4, whiteSpace: "nowrap"},
                }}>
                    {FooterComp}
                </Box>
            )}
        </Card>
    );
}