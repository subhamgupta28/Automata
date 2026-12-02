// EnergyBatteryChartNode.jsx
import React, {useEffect, useMemo, useRef, useState} from "react";
import {Box, Card, ToggleButton, ToggleButtonGroup} from "@mui/material";
import Typography from "@mui/material/Typography";
import {getEnergyAnalytics} from "../../services/apis.jsx";
import {useCardGlowEffect} from "../../utils/useCardGlowEffect.jsx";
import '../../App.css'
import {BarChart} from "@mui/x-charts/BarChart";

const CHART_HEIGHT = 85;   // compact bar strip; stats below carry the detail
const SERIES_COLORS = ["#42a5f5", "#66bb6a", "#ffa726", "#ab47bc", "#26c6da", "#ef5350"];

// ─── pure helpers (exported for testing) ──────────────────────────────────────

/** 1234 -> "1.23 kWh", 480 -> "480 Wh". */
export function formatEnergy(wh) {
    if (wh === null || wh === undefined || Number.isNaN(Number(wh))) return "—";
    const v = Number(wh);
    return Math.abs(v) >= 1000 ? `${(v / 1000).toFixed(2)} kWh` : `${Math.round(v)} Wh`;
}

/**
 * Derives headline numbers from the chart response.
 * `labels[0]` is today, `labels[1]` yesterday, … (the backend returns newest first),
 * and every series has one value per label. Returns null when there is nothing to summarise.
 */
export function summarize(series, labels) {
    if (!Array.isArray(series) || series.length === 0 || !Array.isArray(labels) || labels.length === 0) return null;

    const totals = labels.map((_, i) => series.reduce((sum, s) => sum + (Number(s.data?.[i]) || 0), 0));
    const total = totals.reduce((a, b) => a + b, 0);
    if (total <= 0) return null;

    // Today is still in progress, so the daily average only uses completed days that have data.
    const completed = totals.slice(1).filter(t => t > 0);
    const avgDays = completed.length > 0 ? completed.length : 1;
    const avg = completed.length > 0 ? completed.reduce((a, b) => a + b, 0) / completed.length : totals[0];

    let peakIdx = 0;
    totals.forEach((t, i) => {
        if (t > totals[peakIdx]) peakIdx = i;
    });

    let top = null;
    if (series.length > 1) {
        const perDevice = series
            .map(s => ({name: s.label, total: (s.data ?? []).reduce((a, b) => a + (Number(b) || 0), 0)}))
            .sort((a, b) => b.total - a.total);
        top = {name: perDevice[0].name, total: perDevice[0].total, sharePct: (perDevice[0].total / total) * 100};
    }

    return {
        today: totals[0],
        yesterday: totals[1] ?? 0,
        total,
        avg,
        avgDays,
        peak: {value: totals[peakIdx], label: labels[peakIdx], isToday: peakIdx === 0},
        top,
    };
}

// ─── small UI pieces ──────────────────────────────────────────────────────────

function Stat({label, value, sub}) {
    return (
        <Box sx={{
            flex: "1 1 0", minWidth: 62, px: 0.9, py: 0.4, borderRadius: "8px",
            background: "rgba(255,255,255,0.03)", border: "1px solid rgba(255,255,255,0.06)",
        }}>
            <Typography sx={{fontSize: 8.5, color: "text.disabled", lineHeight: 1.2}}>{label}</Typography>
            <Typography noWrap sx={{fontSize: 12, fontWeight: 700, lineHeight: 1.25}}>{value}</Typography>
            {sub && (
                <Typography noWrap sx={{fontSize: 8, color: "text.disabled", lineHeight: 1.2}}>{sub}</Typography>
            )}
        </Box>
    );
}

export const EnergyBatteryChartNode = React.memo(({id, data, isConnectable, selected}) => {
    const cardRef = useRef(null);
    useCardGlowEffect(cardRef, true);

    const {
        name,
        width,
    } = data.value;

    const vid = id;

    const [status, setStatus] = useState("DISCHARGE");
    const [series, setSeries] = useState([]);
    const [labels, setLabels] = useState([]);

    useEffect(() => {
        let cancelled = false;
        const fetch = async () => {
            try {
                const res = await getEnergyAnalytics(vid, status === "DISCHARGE" ? "totalWh" : "chargeTotalWh");
                if (cancelled) return;
                // Error bodies ({status: "error", msg}) carry no labels/data — keep the chart empty instead of crashing
                if (Array.isArray(res?.labels) && Array.isArray(res?.data)) {
                    setLabels(res.labels);
                    setSeries(res.data);
                } else {
                    setLabels([]);
                    setSeries([]);
                }
            } catch (e) {
                if (!cancelled) {
                    console.error("Failed to load energy chart", e);
                    setLabels([]);
                    setSeries([]);
                }
            }
        }
        fetch();
        return () => {
            cancelled = true;
        };
    }, [status, vid])

    const handleChange = (event, newAlignment) => {
        if (newAlignment !== null) setStatus(newAlignment);
    };

    const valueFormatter = (v) => (v === null || v === undefined ? "—" : formatEnergy(v));

    const chartSeries = useMemo(() => series.map((item, i) => ({
        ...item,
        valueFormatter,
        color: SERIES_COLORS[i % SERIES_COLORS.length],
    })), [series]);

    const summary = useMemo(() => summarize(series, labels), [series, labels]);
    const verb = status === "DISCHARGE" ? "Used" : "Charged";
    const hasChart = series.length > 0 && labels.length > 0 && series.every(s => s.data && s.data.length === labels.length);

    return (
        <Card
            ref={cardRef}
            className="card-glow-container"
            variant="elevated" style={{
            background: 'transparent',
            // border: `1px solid ${C.border}`,
            backgroundColor: 'rgb(0 0 0 / 0%)',
            // Height follows the content so the node actually shrinks; width still comes from the node setting
            height: '100%', minWidth: width, padding: '8px 10px', borderRadius: '12px',
            // boxShadow: "rgb(35 35 35) 0px 0px 120px 6px inset",
            backdropFilter: 'blur(4px)',
            border: "1px solid rgba(255,255,255,0.2)",
        }}>
            <div className="card-glow"/>
            <div style={{
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                marginLeft: '4px',
                marginBottom: '2px'
            }}>
                <Typography style={{fontWeight: 500, fontSize: '13px', letterSpacing: '0.2px', opacity: 0.85}}>
                    {name}
                </Typography>
                <ToggleButtonGroup
                    value={status}
                    size="small"
                    exclusive
                    onChange={handleChange}
                    aria-label="status"
                    style={{height: '22px'}}
                >
                    <ToggleButton
                        value="DISCHARGE"
                        style={{fontSize: '10px', padding: '0 8px', border: 'none', textTransform: 'none'}}
                    >
                        Discharge
                    </ToggleButton>
                    <ToggleButton
                        value="CHARGING"
                        style={{fontSize: '10px', padding: '0 8px', border: 'none', textTransform: 'none'}}
                    >
                        Charge
                    </ToggleButton>
                </ToggleButtonGroup>
            </div>

            {/* headline numbers */}
            {summary ? (
                <Box sx={{display: "flex", gap: 0.6, flexWrap: "wrap", mt: 0.5}}>
                    <Stat label={`${verb} today`} value={formatEnergy(summary.today)}
                          sub={`yesterday ${formatEnergy(summary.yesterday)}`}/>
                    <Stat label={`${verb} · ${labels.length}d`} value={formatEnergy(summary.total)}/>
                    <Stat label="Avg / day" value={formatEnergy(summary.avg)}
                          sub={`last ${summary.avgDays} full day${summary.avgDays === 1 ? "" : "s"}`}/>
                    <Stat label="Peak day" value={formatEnergy(summary.peak.value)}
                          sub={summary.peak.isToday ? `${summary.peak.label} (today)` : summary.peak.label}/>
                    {summary.top && (
                        <Stat label="Top device" value={summary.top.name}
                              sub={`${summary.top.sharePct.toFixed(0)}% · ${formatEnergy(summary.top.total)}`}/>
                    )}
                </Box>
            ) : (
                hasChart && (
                    <Typography sx={{fontSize: 10, color: "text.disabled", mt: 0.5, ml: 0.5}}>
                        No {status === "DISCHARGE" ? "usage" : "charging"} recorded in the last {labels.length} days
                    </Typography>
                )
            )}

            {/* tiny legend, only needed with several devices */}
            {series.length > 1 && (
                <Box sx={{display: "flex", gap: 1.25, flexWrap: "wrap", mt: 0.5, ml: 0.5}}>
                    {series.map((s, i) => (
                        <Box key={s.id ?? s.label} sx={{display: "flex", alignItems: "center", gap: 0.5}}>
                            <Box sx={{
                                width: 7, height: 7, borderRadius: "2px",
                                background: SERIES_COLORS[i % SERIES_COLORS.length]
                            }}/>
                            <Typography sx={{fontSize: 11, color: "text.secondary"}}>{s.label}</Typography>
                        </Box>
                    ))}
                </Box>
            )}

            <Box style={{display: 'flex', justifyContent: 'center'}}>
                {hasChart && (
                    <BarChart
                        height={CHART_HEIGHT}
                        series={chartSeries}
                        xAxis={[{
                            scaleType: 'band',
                            data: labels,
                            disableTicks: true,
                            tickLabelStyle: {fontSize: 11, fill: 'rgba(255,255,255,0.45)'},
                        }]}
                        yAxis={[{
                            position: 'none',
                            disableLine: true,
                            disableTicks: true,
                            tickLabelStyle: {fontSize: 0}
                        }]}
                        borderRadius={2}
                        grid={{horizontal: false, vertical: false}}
                        hideLegend
                        margin={{top: 6, bottom: 4, left: 4, right: 4}}
                        sx={{
                            '& .MuiChartsAxis-line': {stroke: 'rgba(255,255,255,0.12)'},
                            marginTop: 0.5
                        }}
                    />
                )}
            </Box>
        </Card>
    );
});
