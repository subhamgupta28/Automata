/**
 * AnalyticsInsights.jsx
 *
 * Renders the extended fields returned by GET main/analyticsV2/{deviceId}:
 *   meta, insights, hourlyProfile, weekdayProfile, anomalies, correlations, gaps.
 * Every section hides itself when its data is absent, so it degrades gracefully
 * against an older backend or a request made with detailed=false.
 */

import React, {memo, useMemo, useState} from "react";
import {Box, Chip, Stack, Tooltip, Typography} from "@mui/material";
import {BarChart} from "@mui/x-charts";
import dayjs from "dayjs";
import relativeTime from "dayjs/plugin/relativeTime";

dayjs.extend(relativeTime);

const ACCENT = "#f8e697";
const ACCENT_DIM = "rgba(248,230,151,0.10)";
const GLASS = "rgba(255,255,255,0.04)";
const GLASS_B = "rgba(255,255,255,0.07)";
const GOOD = "#66bb6a";
const WARN = "#ffa726";
const BAD = "#ef5350";

const SERIES_COLORS = [
    "#42a5f5", "#66bb6a", "#ff7043", "#ab47bc", "#ffa726",
    "#26c6da", "#f8e697", "#ef5350", "#78909c", "#ec407a",
];

// ─── helpers ──────────────────────────────────────────────────
const cap = (s = "") => s.charAt(0).toUpperCase() + s.slice(1);

function num(v, digits = 1) {
    if (v == null || isNaN(v)) return "—";
    return Number(v).toFixed(digits).replace(/\.0+$/, "");
}

function fmtDuration(secs) {
    if (secs == null) return "—";
    if (secs < 60) return `${Math.round(secs)}s`;
    const d = Math.floor(secs / 86400);
    const h = Math.floor((secs % 86400) / 3600);
    const m = Math.floor((secs % 3600) / 60);
    if (d > 0) return `${d}d ${h}h`;
    if (h > 0) return `${h}h ${m}m`;
    return `${m}m`;
}

function fmtTime(iso) {
    return iso ? dayjs(iso).format("MMM D, HH:mm") : "—";
}

function hourLabel(h) {
    return h == null ? "—" : `${String(h).padStart(2, "0")}:00`;
}

/** Map a category-ish label to a traffic-light colour. */
function toneColor(label = "") {
    const l = String(label).toUpperCase();
    if (["GOOD", "EXCELLENT", "COMFORTABLE", "HEALTHY", "CHARGING", "STEADY"].includes(l)) return GOOD;
    if (["MODERATE", "FAIR", "BUSY", "STUFFY", "DRY", "HUMID", "DISCHARGING"].includes(l)) return WARN;
    return BAD;
}

const SectionTitle = ({children}) => (
    <Typography variant="caption"
                sx={{color: "#666", fontSize: "0.65rem", letterSpacing: "0.08em", display: "block", mb: 0.75}}>
        {children}
    </Typography>
);

// ─── Data quality bar ─────────────────────────────────────────
const DataQualityBar = memo(function DataQualityBar({meta, gaps = []}) {
    if (!meta || meta.totalReadings == null) return null;

    const completeness = meta.completenessPct;
    const cColor = completeness == null ? "#888" : completeness >= 95 ? GOOD : completeness >= 75 ? WARN : BAD;
    const gapTip = gaps.length
        ? gaps.slice(0, 5).map(g => `${fmtTime(g.start)} → ${fmtTime(g.end)} (${fmtDuration(g.seconds)})`).join("\n")
        : "No gaps detected";

    const items = [
        {label: "Readings", value: meta.totalReadings.toLocaleString()},
        {
            label: "Completeness",
            value: completeness == null ? "—" : `${num(completeness)}%`,
            color: cColor,
        },
        {label: "Sample every", value: fmtDuration(meta.medianSampleIntervalSec)},
        {
            label: "Last reading",
            value: meta.lastReading ? dayjs(meta.lastReading).fromNow() : "—",
        },
        {
            label: "Gaps",
            value: meta.gapCount ? `${meta.gapCount} · ${fmtDuration(meta.totalDowntimeSeconds)} lost` : "None",
            color: meta.gapCount ? WARN : GOOD,
            tip: gapTip,
        },
    ];

    return (
        <Box mb={2}>
            <SectionTitle>DATA QUALITY</SectionTitle>
            <Stack direction="row" flexWrap="wrap" gap={1}>
                {items.map(it => (
                    <Tooltip key={it.label} title={<span style={{whiteSpace: "pre-line"}}>{it.tip ?? ""}</span>}
                             disableHoverListener={!it.tip} arrow>
                        <Box sx={{
                            background: GLASS, border: `1px solid ${GLASS_B}`,
                            borderRadius: "10px", px: 1.5, py: 0.75, minWidth: 96,
                        }}>
                            <Typography variant="caption" sx={{color: "#666", fontSize: "0.62rem", display: "block"}}>
                                {it.label}
                            </Typography>
                            <Typography sx={{fontWeight: 700, fontSize: "0.9rem", color: it.color ?? "#fff"}}>
                                {it.value}
                            </Typography>
                        </Box>
                    </Tooltip>
                ))}
            </Stack>
        </Box>
    );
});

// ─── Insight tiles ────────────────────────────────────────────
/** Flattens the sensor-type specific `insights` map into uniform {label, value, sub, color} tiles. */
export function buildTiles(summary) {
    const ins = summary?.insights;
    if (!ins || Object.keys(ins).length === 0) return [];
    const tiles = [];
    const push = (label, value, sub, color) => tiles.push({label, value, sub, color});

    switch (summary.sensorType) {
        case "ENERGY": {
            if (ins.totalEstimatedKwh != null) {
                push("Energy used", `${num(ins.totalEstimatedKwh, 2)} kWh`, "integrated from power readings");
            }
            (ins.power ?? []).forEach(p => {
                const k = cap(p.key);
                if (p.estimatedCost != null) {
                    push(`${k} cost`, num(p.estimatedCost, 2), p.projectedMonthlyCost != null
                        ? `~${num(p.projectedMonthlyCost, 0)} / month` : undefined);
                }
                if (p.projectedMonthlyKwh != null) {
                    push(`${k} / month`, `${num(p.projectedMonthlyKwh, 1)} kWh`, "projected at this rate");
                }
                if (p.peakPower != null) {
                    push(`${k} peak`, num(p.peakPower, 1), fmtTime(p.peakAt));
                }
                if (p.loadFactorPct != null) {
                    push(`${k} load factor`, `${num(p.loadFactorPct)}%`, "avg ÷ peak");
                }
            });
            (ins.battery ?? []).forEach(b => {
                push(`${cap(b.key)}`, `${num(b.current)}%`,
                    `${b.state} · low ${num(b.lowest)} · high ${num(b.highest)}`, toneColor(b.state));
            });
            break;
        }
        case "ENV": {
            const c = ins.comfort;
            if (c) {
                push("Comfort", cap(c.label.toLowerCase()),
                    `Dew ${num(c.dewPointC)}° · feels ${num(c.heatIndexC)}°`, toneColor(c.label));
            }
            Object.entries(ins.currentCategories ?? {}).forEach(([k, cat]) => {
                push(cap(k), cat.replaceAll("_", " "), "current level", toneColor(cat));
            });
            (ins.thresholdExceedance ?? []).forEach(t => {
                const pct = t.pctTimeAbove;
                push(`${cap(t.key)} > ${t.threshold}`, `${num(pct)}%`, "of time above limit",
                    pct === 0 ? GOOD : pct < 10 ? WARN : BAD);
            });
            if (ins.worstAirQualityHour) {
                push("Worst air", hourLabel(ins.worstAirQualityHour.hour), cap(ins.worstAirQualityHour.key));
            }
            break;
        }
        case "PRESENCE": {
            (ins.presence ?? []).forEach(p => {
                push(`${cap(p.key)} active`, `${num(p.activePct)}%`, `${p.activations} activations`);
                if (p.busiestHour != null) push(`${cap(p.key)} busiest`, hourLabel(p.busiestHour), `quietest ${hourLabel(p.quietestHour)}`);
            });
            break;
        }
        case "LIGHT": {
            const l = ins.light;
            if (l) {
                push("Brightest hour", hourLabel(l.brightestHour), `peak ${num(l.peak)} at ${fmtTime(l.peakAt)}`);
                push("Bright hours / day", String(l.brightHoursPerDay), "avg ≥ 100 lux");
                push("Darkest hour", hourLabel(l.darkestHour));
            }
            break;
        }
        case "SYSTEM": {
            if (ins.healthScore != null) {
                push("Health", `${ins.healthScore}/100`, cap(ins.healthLabel.toLowerCase()), toneColor(ins.healthLabel));
            }
            (ins.resourceUsage ?? []).forEach(r => {
                push(cap(r.key), `p95 ${num(r.p95)}`, `avg ${num(r.avg)} · peak ${num(r.peak)}`,
                    r.p95 >= 90 ? BAD : r.p95 >= 70 ? WARN : GOOD);
            });
            if (ins.currentUptime != null) {
                push("Uptime", fmtDuration(ins.currentUptime), ins.rebootDetected ? "reboot detected in window" : undefined,
                    ins.rebootDetected ? WARN : undefined);
            }
            break;
        }
        default:
            break;
    }

    if (ins.mostVolatileAttribute) {
        push("Most volatile", cap(ins.mostVolatileAttribute.key),
            `CV ${num(ins.mostVolatileAttribute.coefficientOfVariation, 2)}`);
    }
    return tiles;
}

const InsightTiles = memo(function InsightTiles({summary}) {
    const tiles = useMemo(() => buildTiles(summary), [summary]);
    if (tiles.length === 0) return null;
    return (
        <Box mb={2}>
            <SectionTitle>INSIGHTS</SectionTitle>
            <Stack direction="row" flexWrap="wrap" gap={1}>
                {tiles.map((t, i) => (
                    <Box key={`${t.label}-${i}`} sx={{
                        background: GLASS, border: `1px solid ${t.color ? `${t.color}44` : GLASS_B}`,
                        borderRadius: "10px", px: 1.5, py: 0.75, minWidth: 110,
                    }}>
                        <Typography variant="caption" sx={{color: "#666", fontSize: "0.62rem", display: "block"}}>
                            {t.label}
                        </Typography>
                        <Typography sx={{fontWeight: 700, fontSize: "0.95rem", color: t.color ?? "#fff"}}>
                            {t.value}
                        </Typography>
                        {t.sub && (
                            <Typography variant="caption" sx={{color: "#777", fontSize: "0.58rem", display: "block"}}>
                                {t.sub}
                            </Typography>
                        )}
                    </Box>
                ))}
            </Stack>
        </Box>
    );
});

// ─── Daily / weekly rhythm ────────────────────────────────────
const RhythmChart = memo(function RhythmChart({hourlyProfile, weekdayProfile, attributes = []}) {
    const [mode, setMode] = useState("hour");
    const [selected, setSelected] = useState(null);

    const rows = mode === "hour" ? hourlyProfile : weekdayProfile;
    const hasData = rows && rows.length > 0;

    // Only offer attributes that actually have profile data
    const options = useMemo(() => {
        if (!hasData) return [];
        return attributes.filter(k => rows.some(r => r[k] != null));
    }, [rows, attributes, hasData]);

    // Fall back to the first available attribute when none (or a stale one) is selected
    const attr = options.includes(selected) ? selected : options[0];

    if (!hasData || options.length === 0 || attr == null) return null;

    const idx = attributes.indexOf(attr);
    const labels = rows.map(r => (mode === "hour" ? String(r.hour).padStart(2, "0") : r.day));
    const data = rows.map(r => (r[attr] == null ? null : Number(r[attr])));

    return (
        <Box mb={2}>
            <Stack direction="row" alignItems="center" gap={0.75} flexWrap="wrap" mb={0.5}>
                <SectionTitle>TYPICAL {mode === "hour" ? "DAY" : "WEEK"} (AVERAGE, IST)</SectionTitle>
                {[["hour", "By hour"], ["day", "By weekday"]].map(([m, label]) => (
                    <Chip key={m} label={label} size="small" onClick={() => setMode(m)} sx={{
                        fontSize: "0.65rem", height: 22,
                        bgcolor: mode === m ? ACCENT_DIM : GLASS, color: mode === m ? ACCENT : "#666",
                        border: `1px solid ${mode === m ? ACCENT : GLASS_B}`,
                    }}/>
                ))}
            </Stack>
            <Stack direction="row" gap={0.5} flexWrap="wrap" mb={0.5}>
                {options.map(k => (
                    <Chip key={k} label={cap(k)} size="small" onClick={() => setSelected(k)} sx={{
                        fontSize: "0.62rem", height: 20,
                        bgcolor: attr === k ? ACCENT_DIM : "transparent", color: attr === k ? ACCENT : "#777",
                        border: `1px solid ${attr === k ? ACCENT : GLASS_B}`,
                    }}/>
                ))}
            </Stack>
            <BarChart
                xAxis={[{scaleType: "band", data: labels}]}
                series={[{label: cap(attr), data, color: SERIES_COLORS[idx % SERIES_COLORS.length]}]}
                height={180}
                hideLegend
            />
        </Box>
    );
});

// ─── Anomalies ────────────────────────────────────────────────
const AnomalyList = memo(function AnomalyList({anomalies = []}) {
    if (anomalies.length === 0) return null;
    return (
        <Box mb={2}>
            <SectionTitle>UNUSUAL READINGS ({anomalies.length})</SectionTitle>
            <Stack gap={0.5}>
                {anomalies.slice(0, 8).map((a, i) => {
                    const spike = a.kind === "SPIKE";
                    return (
                        <Stack key={`${a.key}-${a.at}-${i}`} direction="row" alignItems="center" gap={1} sx={{
                            background: GLASS, border: `1px solid ${GLASS_B}`, borderRadius: "8px", px: 1.25, py: 0.5,
                        }}>
                            <Typography sx={{color: spike ? BAD : "#42a5f5", fontSize: "0.8rem", width: 16}}>
                                {spike ? "▲" : "▼"}
                            </Typography>
                            <Typography sx={{color: "#fff", fontSize: "0.78rem", fontWeight: 600}}>
                                {cap(a.key)} {num(a.value, 2)}
                            </Typography>
                            <Typography sx={{color: "#777", fontSize: "0.68rem", flex: 1}}>
                                {fmtTime(a.at)}
                            </Typography>
                            <Typography sx={{color: "#888", fontSize: "0.68rem"}}>
                                {a.zScore > 0 ? "+" : ""}{num(a.zScore)}σ
                            </Typography>
                        </Stack>
                    );
                })}
            </Stack>
        </Box>
    );
});

// ─── Correlations ─────────────────────────────────────────────
const CorrelationList = memo(function CorrelationList({correlations = []}) {
    if (correlations.length === 0) return null;
    return (
        <Box mb={2}>
            <SectionTitle>RELATED READINGS</SectionTitle>
            <Stack gap={0.5}>
                {correlations.slice(0, 6).map(c => {
                    const pos = c.r > 0;
                    const w = Math.round(Math.abs(c.r) * 100);
                    return (
                        <Tooltip key={`${c.keyA}-${c.keyB}`} arrow
                                 title={`${pos ? "Rise" : "Move opposite"} together · r = ${c.r} over ${c.samples.toLocaleString()} samples`}>
                            <Box sx={{
                                background: GLASS, border: `1px solid ${GLASS_B}`, borderRadius: "8px",
                                px: 1.25, py: 0.5,
                            }}>
                                <Stack direction="row" justifyContent="space-between">
                                    <Typography sx={{color: "#ddd", fontSize: "0.75rem"}}>
                                        {cap(c.keyA)} ↔ {cap(c.keyB)}
                                    </Typography>
                                    <Typography sx={{color: pos ? GOOD : "#42a5f5", fontSize: "0.7rem", fontWeight: 700}}>
                                        {pos ? "+" : ""}{num(c.r, 2)} {c.strength === "STRONG" ? "strong" : "moderate"}
                                    </Typography>
                                </Stack>
                                <Box sx={{height: 3, borderRadius: 2, mt: 0.5, background: GLASS_B}}>
                                    <Box sx={{
                                        height: 3, borderRadius: 2, width: `${w}%`,
                                        background: pos ? GOOD : "#42a5f5",
                                    }}/>
                                </Box>
                            </Box>
                        </Tooltip>
                    );
                })}
            </Stack>
        </Box>
    );
});

// ─── Public component ─────────────────────────────────────────
function AnalyticsInsights({summary}) {
    if (!summary) return null;
    const {
        meta, gaps, hourlyProfile, weekdayProfile, anomalies, correlations, attributes = [],
    } = summary;

    // Nothing extended came back (old backend / detailed=false)
    if (!meta && !summary.insights && !hourlyProfile) return null;

    return (
        <Box mt={2}>
            <DataQualityBar meta={meta} gaps={gaps}/>
            <InsightTiles summary={summary}/>
            <RhythmChart hourlyProfile={hourlyProfile} weekdayProfile={weekdayProfile} attributes={attributes}/>
            <AnomalyList anomalies={anomalies}/>
            <CorrelationList correlations={correlations}/>
        </Box>
    );
}

export default memo(AnalyticsInsights);
