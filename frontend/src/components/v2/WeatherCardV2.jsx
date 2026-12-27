import React, {useEffect, useId, useMemo, useRef, useState} from "react";
import {Box, Card, Chip, Typography} from "@mui/material";
import NotificationsIcon from "@mui/icons-material/Notifications";
import GridViewIcon from "@mui/icons-material/GridView";
import AlarmIcon from "@mui/icons-material/Alarm";
import HomeIcon from "@mui/icons-material/Home";
import WindowIcon from "@mui/icons-material/Window";
import LockOpenIcon from "@mui/icons-material/LockOpen";
import LockIcon from "@mui/icons-material/Lock";
import PeopleIcon from "@mui/icons-material/People";
import OpacityIcon from "@mui/icons-material/Opacity";
import {
    CheckCircleOutline,
    DeviceThermostat,
    ErrorOutline,
    Masks,
    Place,
    SignalWifiStatusbarConnectedNoInternet4,
    Speed,
    SwapVert,
    TrendingDown,
    TrendingFlat,
    TrendingUp,
    Update,
    WarningAmberOutlined,
    WaterDrop,
    WbSunny,
} from "@mui/icons-material";
import AirIcon from '@mui/icons-material/Air';
import Co2Icon from '@mui/icons-material/Co2';
import ScienceIcon from '@mui/icons-material/Science';
import dayjs from "dayjs";
import '/src/App.css'
import {useDeviceLiveData} from "../../services/DeviceDataProvider.jsx";
import {
    fetchOutdoorWeather,
    fetchWeatherForecast,
    getAutomationAnalyticsSummary,
    getRecentDeviceData
} from "../../services/apis.jsx";
import {useCachedDevices} from "../../services/AppCacheContext.jsx";
import {CustomModal} from "../home/CustomModal.jsx";
import {useCardGlowEffect} from "../../utils/useCardGlowEffect.jsx";
import GasMeterIcon from '@mui/icons-material/GasMeter';
import ShinyText from "../charts/ShinyText.jsx";
import Tooltip from "@mui/material/Tooltip";
import {useGeolocation} from "../../utils/useGeolocation.jsx";
import {useLocationName} from "../../utils/useLocationName.jsx";

// ─── Design tokens (unchanged) ────────────────────────────────────────────────
export const C = {
    bg: "#111111",
    card: "#1c1c1e",
    cardAlt: "#242426",
    border: "#2c2c2e",
    text: "#ffffff",
    muted: "#8a8a8e",
    dim: "#5a5a5e",
    yellow: "#f5c842",
    green: "#4caf50",
    red: "#e53935",
};

// "#rrggbb" + alpha (0-1) → "#rrggbbaa"
const withAlpha = (hex, a) =>
    hex.length === 7 ? hex + Math.round(a * 255).toString(16).padStart(2, "0") : hex;

const GREETINGS = {
    lateNight: [
        name => `Still up, ${name}?`,
        name => `Burning the midnight oil, ${name}?`,
        name => `The night owl stirs… hey ${name}.`,
        name => `Can't sleep, ${name}?`,
    ],
    earlyMorn: [
        name => `Rise and shine, ${name}!`,
        name => `You're up early, ${name}.`,
        name => `The early bird, ${name}!`,
        name => `Dawn's barely here — morning, ${name}.`,
    ],
    morning: [
        name => `Good morning, ${name}!`,
        name => `Morning, ${name}! ☀️`,
        name => `Hope your coffee's ready, ${name}.`,
        name => `A fine morning to you, ${name}.`,
    ],
    midday: [
        name => `Good afternoon, ${name}!`,
        name => `Lunchtime thoughts, ${name}?`,
        name => `High noon, ${name}!`,
    ],
    afternoon: [
        name => `Good afternoon, ${name}!`,
        name => `Afternoon, ${name} — how's the day going?`,
        name => `Getting through the afternoon, ${name}?`,
    ],
    evening: [
        name => `Good evening, ${name}!`,
        name => `Winding down, ${name}?`,
        name => `Evening, ${name}. Long day?`,
        name => `The day's end approaches, ${name}.`,
    ],
    night: [
        name => `Good night, ${name}!`,
        name => `Getting late, ${name}.`,
        name => `Wrapping up for the night, ${name}?`,
    ],
};

function buildGreeting(hour, name) {
    const slot =
        hour < 4 ? 'lateNight' :
            hour < 6 ? 'earlyMorn' :
                hour < 12 ? 'morning' :
                    hour < 14 ? 'midday' :
                        hour < 18 ? 'afternoon' :
                            hour < 21 ? 'evening' : 'night';

    const pool = GREETINGS[slot];
    return pool[Math.floor(Math.random() * pool.length)](name);
}

// ─── Derived metrics & thresholds ─────────────────────────────────────────────
const STATUS = {
    good: level => ({level: 0, color: C.green}),
    mid: level => ({level: 1, color: C.yellow}),
    bad: level => ({level: 2, color: C.red}),
};
const mk = (kind, label) => ({...STATUS[kind](), label});

/** Magnus-formula dew point (°C) */
function dewPoint(tempC, rh) {
    const temp = Number(tempC);
    const humidity = Number(rh);

    if (
        !Number.isFinite(temp) ||
        !Number.isFinite(humidity) ||
        humidity <= 0 ||
        humidity > 100
    ) {
        return null;
    }

    const a = 17.62;
    const b = 243.12;

    const g =
        Math.log(humidity / 100) +
        (a * temp) / (b + temp);

    return (b * g) / (a - g);
}

function dewComfort(dp) {
    if (dp == null) return null;
    if (dp < 10) return mk("good", "Dry");
    if (dp < 16) return mk("good", "Comfortable");
    if (dp < 20) return mk("mid", "Sticky");
    return mk("bad", "Oppressive");
}

const statusFns = {
    temp: v => v == null ? null : v < 18 ? mk("mid", "Cool") : v <= 27 ? mk("good", "Comfy") : v <= 30 ? mk("mid", "Warm") : mk("bad", "Hot"),
    humid: v => v == null ? null : v < 30 ? mk("mid", "Dry") : v <= 60 ? mk("good", "Ideal") : v <= 70 ? mk("mid", "Humid") : mk("bad", "Damp"),
    aqi: v => v == null ? null : v <= 50 ? mk("good", "Good") : v <= 100 ? mk("mid", "Moderate") : mk("bad", "Unhealthy"),
    co2: v => v == null ? null : v < 800 ? mk("good", "Fresh") : v < 1200 ? mk("mid", "Okay") : mk("bad", "Stuffy"),
    eCo2: v => v == null ? null : v < 800 ? mk("good", "Fresh") : v < 1200 ? mk("mid", "Okay") : mk("bad", "Stuffy"),
    ch2o: v => v == null ? null : v <= 80 ? mk("good", "Safe") : v <= 160 ? mk("mid", "Elevated") : mk("bad", "High"),
    tvoc: v => v == null ? null : v <= 0.5 ? mk("good", "Low") : v <= 1 ? mk("mid", "Elevated") : mk("bad", "High"),
    lux: v => v == null ? null : v < 10 ? {level: 0, color: C.muted, label: "Dark"} : v < 150 ? {
        level: 0,
        color: C.muted,
        label: "Dim"
    } : v < 1000 ? {level: 0, color: C.yellow, label: "Bright"} : {level: 0, color: C.yellow, label: "Very bright"},
};

/** Worst-of status across the air-quality sensors */
function overallAir(live) {
    const checks = ["aqi", "co2", "tvoc", "ch2o"]
        .map(k => statusFns[k](live[k]))
        .filter(Boolean);
    if (!checks.length) return null;
    const worst = checks.reduce((a, b) => (b.level > a.level ? b : a));
    return worst.level === 0 ? mk("good", "Air is clean")
        : worst.level === 1 ? mk("mid", "Air is fair")
            : mk("bad", "Air needs attention");
}

/** Trend between first and last sample in the rolling window */
function trendOf(history = []) {
    if (history.length < 5) return null;
    const first = history[0], last = history[history.length - 1];
    const base = Math.abs(first) || 1;
    const delta = (last - first) / base;
    if (Math.abs(delta) < 0.02) return "flat";
    return delta > 0 ? "up" : "down";
}

function useNow(intervalMs = 15000) {
    const [now, setNow] = useState(Date.now());
    useEffect(() => {
        const t = setInterval(() => setNow(Date.now()), intervalMs);
        return () => clearInterval(t);
    }, [intervalMs]);
    return now;
}

function agoLabel(ts, now) {
    if (!ts) return "waiting…";
    const s = Math.max(0, Math.round((now - ts) / 1000));
    if (s < 10) return "just now";
    if (s < 60) return `${s}s ago`;
    const m = Math.floor(s / 60);
    return m < 60 ? `${m}m ago` : `${Math.floor(m / 60)}h ago`;
}

// ─── Automation Pill ──────────────────────────────────────────────────────────
function AutomationPill({icon, value, label, color, tooltip}) {
    return (
        <Tooltip title={tooltip ?? ""} placement="bottom" arrow>
            <Box
                sx={{
                    display: "flex",
                    alignItems: "center",
                    gap: 0.5,
                    px: 1,
                    py: 0.4,
                    borderRadius: "999px",
                    backgroundColor: withAlpha(color, 0.1),
                    border: `1px solid ${withAlpha(color, 0.35)}`,
                    cursor: "default",
                    fontSize: 14,
                    lineHeight: 1,
                    color,
                    whiteSpace: "nowrap",
                    userSelect: "none",
                }}
            >
                <Box sx={{fontSize: 15, display: "flex", alignItems: "center"}}>{icon}</Box>
                <Typography sx={{fontSize: 14, fontWeight: 700, color}}>
                    {value}
                </Typography>
                {label && (
                    <Typography sx={{fontSize: 14, color: C.muted}}>
                        {label}
                    </Typography>
                )}
            </Box>
        </Tooltip>
    );
}

// ─── Automation Summary Chips (inline, no fetch — data is passed in) ──────────
function AutomationSummaryChips({summary}) {
    if (!summary) return null;
    const {total, healthy, warnings, errors, totalUndelivered, totalSlowEvals, periodicServiceEnabled} = summary;

    return (
        <>
            {periodicServiceEnabled ? (
                <>
                    <AutomationPill
                        icon={<CheckCircleOutline sx={{fontSize: 13}}/>}
                        value={`${healthy}/${total}`}
                        label="healthy"
                        color="#22c55e"
                        tooltip="Automations with no errors or delivery failures"
                    />
                    {warnings > 0 && (
                        <AutomationPill
                            icon={<WarningAmberOutlined sx={{fontSize: 13}}/>}
                            value={warnings}
                            label="warn"
                            color="#f59e0b"
                            tooltip="Automations with slow evaluations or minor issues"
                        />
                    )}
                    {errors > 0 && (
                        <AutomationPill
                            icon={<ErrorOutline sx={{fontSize: 13}}/>}
                            value={errors}
                            label="err"
                            color="#ef4444"
                            tooltip="Automations with dispatch errors or evaluation exceptions"
                        />
                    )}
                    {totalUndelivered > 0 && (
                        <AutomationPill
                            icon={<SignalWifiStatusbarConnectedNoInternet4 sx={{fontSize: 13}}/>}
                            value={totalUndelivered}
                            label="undelivered"
                            color="#f59e0b"
                            tooltip="Total actions with no device ACK"
                        />
                    )}
                    {totalSlowEvals > 0 && (
                        <AutomationPill
                            icon={<WarningAmberOutlined sx={{fontSize: 13}}/>}
                            value={totalSlowEvals}
                            label="slow"
                            color="#60a5fa"
                            tooltip="Evaluations exceeding the 200ms threshold"
                        />
                    )}
                </>
            ) : (
                <AutomationPill
                    icon={<ErrorOutline sx={{fontSize: 13}}/>}
                    value="Automations are disabled"
                    label=""
                    color="#ef4444"
                    tooltip="Automations are disabled"
                />
            )}
        </>
    );
}

// ─── Chips ────────────────────────────────────────────────────────────────────
function buildChips({notifications, scenes, alarm, location, windowsOpen, doorLocked, occupancy}) {
    return [
        notifications != null && {
            icon: <NotificationsIcon sx={{fontSize: 16, color: notifications > 0 ? C.yellow : C.muted}}/>,
            label: String(notifications),
        },
        scenes != null && {
            icon: <GridViewIcon sx={{fontSize: 16, color: C.muted}}/>,
            label: String(scenes),
        },
        alarm && {
            icon: <AlarmIcon sx={{fontSize: 16, color: C.muted}}/>,
            label: alarm,
        },
        location && {
            icon: <HomeIcon sx={{fontSize: 16, color: C.muted}}/>,
            label: location,
        },
        windowsOpen != null && {
            icon: <WindowIcon sx={{fontSize: 16, color: C.muted}}/>,
            label: String(windowsOpen),
        },
        doorLocked != null && {
            icon: doorLocked
                ? <LockIcon sx={{fontSize: 16, color: C.muted}}/>
                : <LockOpenIcon sx={{fontSize: 16, color: C.muted}}/>,
            label: "",
        },
        occupancy != null && {
            icon: <PeopleIcon sx={{fontSize: 16, color: C.muted}}/>,
            label: occupancy > 0 ? String(occupancy) : "",
        },
    ].filter(Boolean);
}

// ─── Device helpers ───────────────────────────────────────────────────────────
function getDevicesWithCO2(attributes) {
    if (!attributes || typeof attributes !== "object") return [];
    return Object.entries(attributes)
        .filter(([_, attrs]) => Array.isArray(attrs) && attrs.some(a => a?.key === "co2"))
        .map(([deviceId]) => deviceId);
}

// ─── Weather icon mapper ───────────────────────────────────────────────────────
function getWeatherIconFile(conditionLabel = "", isNight = false) {
    const c = conditionLabel.toLowerCase();

    if (c.includes("thunder") || c.includes("storm")) return "thunder.svg";
    if (c.includes("snow") || c.includes("blizzard")) return "snowy-4.svg";
    if (c.includes("sleet") || c.includes("freezing rain")) return "snowy-6.svg";
    if (c.includes("heavy rain") || c.includes("shower")) return isNight ? "rainy-6.svg" : "rainy-5.svg";
    if (c.includes("rain") || c.includes("drizzle")) return isNight ? "rainy-4.svg" : "rainy-3.svg";
    if (c.includes("overcast") || c.includes("fog") || c.includes("mist")) return "cloudy.svg";
    if (c.includes("mostly cloudy") || c.includes("broken"))
        return isNight ? "cloudy-night-3.svg" : "cloudy-day-3.svg";
    if (c.includes("partly cloudy") || c.includes("few clouds"))
        return isNight ? "cloudy-night-1.svg" : "cloudy-day-1.svg";
    if (c.includes("cloudy"))
        return isNight ? "cloudy-night-2.svg" : "cloudy-day-2.svg";
    if (c.includes("clear") || c.includes("sunny"))
        return isNight ? "night.svg" : "day.svg";

    // fallback
    return isNight ? "night.svg" : "day.svg";
}

// ─── Inline weather widget ────────────────────────────────────────────────────
function WeatherInline({weather, live, hour, iconBasePath = "/icons/weather/", feelsLike}) {
    const isNight = hour < 6 || hour >= 21;

    const conditionLabel =
        weather?.conditionLabel ??
        weather?.label ??
        (live?.temp != null
            ? live.temp >= 30 ? "Sunny" : live.temp >= 20 ? "Partly cloudy" : "Cloudy"
            : null);

    const temperature =
        weather?.temperature ??
        (weather?.temp ? parseFloat(weather.temp) : null) ??
        live?.outTemp ??
        live?.temp;

    if (!conditionLabel && temperature == null) return null;

    const iconFile = getWeatherIconFile(conditionLabel ?? "", isNight);
    const iconSrc = `${iconBasePath}${iconFile}`;

    return (
        <Box sx={{display: "flex", alignItems: "center", gap: 0.75, mt: 0.5}}>
            <Box
                component="img"
                src={iconSrc}
                alt={conditionLabel ?? "weather"}
                sx={{
                    width: 100,
                    flexShrink: 0,
                    scale: 1.5,
                    filter: "drop-shadow(0 4px 14px rgba(245,200,66,0.18))",
                }}
            />
            <Box>
                {temperature != null && (
                    <Typography
                        sx={{fontSize: 40, fontWeight: 700, lineHeight: 1, color: C.text, letterSpacing: "-0.02em"}}>
                        {typeof temperature === "number" ? temperature.toFixed(1) : temperature}
                        <Box component="span" sx={{fontSize: 22, color: C.muted, fontWeight: 400, ml: 0.3}}>°C</Box>
                    </Typography>
                )}
                {conditionLabel && (
                    <Typography sx={{fontSize: 18, color: C.muted, lineHeight: 1.25}}>
                        {conditionLabel}
                    </Typography>
                )}
                {feelsLike != null && (
                    <Typography sx={{fontSize: 13, color: C.dim, lineHeight: 1.3}}>
                        Feels like {Math.round(feelsLike)}°
                    </Typography>
                )}
            </Box>
        </Box>
    );
}

const DAY_NAMES = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

function getForecastIcon(conditionLabel = "") {
    const c = conditionLabel.toLowerCase();
    if (c.includes("thunder") || c.includes("storm")) return "⛈";
    if (c.includes("snow")) return "❄️";
    if (c.includes("heavy rain") || c.includes("shower")) return "🌧";
    if (c.includes("rain") || c.includes("drizzle")) return "🌦";
    if (c.includes("overcast") || c.includes("fog")) return "☁️";
    if (c.includes("partly cloudy") || c.includes("cloudy")) return "🌤";
    if (c.includes("clear") || c.includes("sunny")) return "☀️";
    return "🌡";
}

function ForecastStrip({days = []}) {
    if (!days.length) return null;
    // Range bar scale across the whole strip
    const lo = Math.min(...days.map(d => d.tempMin));
    const hi = Math.max(...days.map(d => d.tempMax));
    const span = hi - lo || 1;
    const todayStr = dayjs().format("YYYY-MM-DD");

    return (
        <Box sx={{display: "flex", gap: 0.8}}>
            {days.map((d, i) => {
                const dateObj = new Date(d.date);
                const isToday = dayjs(d.date).format("YYYY-MM-DD") === todayStr;
                const dayName = isToday ? "Today" : DAY_NAMES[dateObj.getDay()];
                const left = ((d.tempMin - lo) / span) * 100;
                const width = Math.max(((d.tempMax - d.tempMin) / span) * 100, 8);
                const rain = d.precipitationProbability ?? d.precipProb ?? d.rainChance ?? null;
                return (
                    <Box
                        key={i}
                        sx={{
                            display: "flex",
                            flexDirection: "column",
                            gap: 0.6,
                            px: 1.6,
                            py: 0.9,
                            borderRadius: "12px",
                            border: `1px solid ${isToday ? withAlpha(C.yellow, 0.35) : C.border}`,
                            boxShadow: "rgb(30 30 30) 0px 0px 16px 6px inset",
                            minWidth: 96,
                        }}
                    >
                        <Box sx={{display: "flex", alignItems: "center", gap: 1.2}}>
                            <Typography sx={{fontSize: 26, lineHeight: 1}}>
                                {getForecastIcon(d.conditionLabel)}
                            </Typography>
                            <Box>
                                <Typography sx={{
                                    fontSize: 12,
                                    color: isToday ? C.yellow : C.muted,
                                    fontWeight: 700,
                                    letterSpacing: "0.08em",
                                    textTransform: "uppercase",
                                    lineHeight: 1.2,
                                }}>
                                    {dayName}
                                </Typography>
                                <Box sx={{display: "flex", gap: "8px", alignItems: "baseline"}}>
                                    <Typography sx={{fontSize: 17, fontWeight: 500, color: C.text}}>
                                        {Math.round(d.tempMax)}°
                                    </Typography>
                                    <Typography sx={{fontSize: 13, color: C.dim}}>
                                        {Math.round(d.tempMin)}°
                                    </Typography>
                                </Box>
                            </Box>
                        </Box>
                        {/* temperature range bar */}
                        <Box sx={{position: "relative", height: 4, borderRadius: 2, backgroundColor: C.border}}>
                            <Box sx={{
                                position: "absolute",
                                left: `${left}%`,
                                width: `${width}%`,
                                top: 0,
                                bottom: 0,
                                borderRadius: 2,
                                background: `linear-gradient(90deg, #5ab4d6, ${C.yellow})`,
                            }}/>
                        </Box>
                        {rain != null && (
                            <Box sx={{display: "flex", alignItems: "center", gap: 0.4}}>
                                <WaterDrop sx={{fontSize: 11, color: "#60a5fa"}}/>
                                <Typography sx={{fontSize: 11, color: C.muted}}>{Math.round(rain)}%</Typography>
                            </Box>
                        )}
                    </Box>
                );
            })}
        </Box>
    );
}

// ─── Insights row (derived data points) ───────────────────────────────────────
function InsightPill({icon, label, value, color = C.muted, tooltip}) {
    return (
        <Tooltip title={tooltip ?? ""} placement="top" arrow>
            <Box
                sx={{
                    display: "flex",
                    alignItems: "center",
                    gap: 0.7,
                    px: 1.2,
                    py: 0.55,
                    borderRadius: "999px",
                    backgroundColor: color === C.muted ? "rgb(255 255 255 / 0.02)" : withAlpha(color, 0.1),
                    border: `1px solid ${color === C.muted ? C.border : withAlpha(color, 0.35)}`,
                    whiteSpace: "nowrap",
                    userSelect: "none",
                    cursor: "default",
                }}
            >
                <Box sx={{display: "flex", alignItems: "center", color}}>{icon}</Box>
                {label && <Typography sx={{fontSize: 13, color: C.muted, lineHeight: 1}}>{label}</Typography>}
                <Typography
                    sx={{fontSize: 13, fontWeight: 600, color: color === C.muted ? C.text : color, lineHeight: 1}}>
                    {value}
                </Typography>
            </Box>
        </Tooltip>
    );
}

function InsightsRow({live, outdoor, locationName, lastUpdated, now}) {
    const air = overallAir(live);
    const dp = dewPoint(live.temp, live.humid);
    const dpStatus = dewComfort(dp);
    const outTemp = outdoor?.temperature;
    const diff = live.temp != null && outTemp != null ? live.temp - outTemp : null;

    const outHumid = outdoor?.humidity ?? outdoor?.relativeHumidity ?? null;
    const wind = outdoor?.windSpeed ?? outdoor?.windspeed ?? null;
    const uv = outdoor?.uvIndex ?? outdoor?.uv ?? null;
    const pressure = outdoor?.pressure ?? outdoor?.surfacePressure ?? null;
    const uvColor = uv == null ? C.muted : uv < 3 ? C.green : uv < 6 ? C.yellow : C.red;

    return (
        <Box sx={{display: "flex", flexWrap: "wrap", gap: 0.8, px: 1.0, pt: 1.2, pb: 0.4, alignItems: "center"}}>
            {air && (
                <InsightPill
                    icon={<Masks sx={{fontSize: 16}}/>}
                    value={air.label}
                    color={air.color}
                    tooltip="Worst reading across AQI, CO₂, TVOC and CH₂O"
                />
            )}
            {dp != null && (
                <InsightPill
                    icon={<WaterDrop sx={{fontSize: 16}}/>}
                    label="Dew point"
                    value={`${dp.toFixed(1)}°C · ${dpStatus.label}`}
                    color={dpStatus.color}
                    tooltip="Calculated from indoor temperature and humidity"
                />
            )}
            {diff != null && (
                <InsightPill
                    icon={<SwapVert sx={{fontSize: 16}}/>}
                    label="Inside vs outside"
                    value={`${diff > 0 ? "+" : ""}${diff.toFixed(1)}°C`}
                    tooltip="Indoor temperature minus outdoor temperature"
                />
            )}
            {outHumid != null && (
                <InsightPill
                    icon={<OpacityIcon sx={{fontSize: 16}}/>}
                    label="Outside humidity"
                    value={`${Math.round(outHumid)}%`}
                />
            )}
            {wind != null && (
                <InsightPill
                    icon={<AirIcon sx={{fontSize: 16}}/>}
                    label="Wind"
                    value={`${Math.round(wind)} km/h`}
                />
            )}
            {uv != null && (
                <InsightPill
                    icon={<WbSunny sx={{fontSize: 16}}/>}
                    label="UV"
                    value={Number(uv).toFixed(1)}
                    color={uvColor}
                />
            )}
            {pressure != null && (
                <InsightPill
                    icon={<Speed sx={{fontSize: 16}}/>}
                    label="Pressure"
                    value={`${Math.round(pressure)} hPa`}
                />
            )}
            {live.outTemp != null && (
                <InsightPill
                    icon={<DeviceThermostat sx={{fontSize: 16}}/>}
                    label="Outdoor sensor"
                    value={`${live.outTemp}°C${live.outHumid != null ? ` · ${live.outHumid}%` : ""}`}
                    tooltip="Secondary device reading"
                />
            )}
            <Box sx={{flex: 1}}/>
            <InsightPill
                icon={<Update sx={{fontSize: 16}}/>}
                value={agoLabel(lastUpdated, now)}
                tooltip="Last sensor update"
            />
        </Box>
    );
}

// ─── TopBar ───────────────────────────────────────────────────────────────────
export function TopBar({
                           alertMessage,
                           userName = "",
                           avatarLetter,
                           avatarColor = C.yellow,
                           userRoom = "",
                           time,
                           weather,
                           homeStats,
                           alarm,
                           chips: chipsProp,
                           notifications,
                           scenes,
                           occupancy,
                           location = "Home",
                           live, outdoor,
                           automationSummary,
                           weatherIconBasePath = "/icons/weather/",
                           forecast = [],
                           locationName,
                       }) {
    const hour = time ? parseInt(time.split(":")[0], 10) : new Date().getHours();
    const greeting = useMemo(() => buildGreeting(hour, userName), [hour, userName]);
    const chips = chipsProp ?? buildChips({
        notifications, scenes, alarm, location,
        windowsOpen: homeStats?.windowsOpen,
        doorLocked: homeStats?.doorLocked,
        occupancy,
    });
    const alert = weather?.todayAlert ?? null;
    const [alertMsg, setAlertMsg] = useState("");
    useEffect(() => {
        if (alertMessage?.severity) {
            setAlertMsg(alertMessage.message);
        }
    }, [alertMessage]);
    const ALERT_COLORS = {
        thunderstorm: "#f59e0b",
        "rain showers": "#60a5fa",
        snow: "#a5b4fc",
        rain: "#60a5fa",
        drizzle: "#93c5fd",
        "possible rain": "#8a8a8e",
    };
    const alertColor = alert
        ? Object.entries(ALERT_COLORS).find(([k]) => alert.toLowerCase().includes(k))?.[1] ?? "#8a8a8e"
        : null;
    const feelsLike = outdoor?.apparentTemperature ?? outdoor?.feelsLike ?? null;

    return (
        <Box sx={{display: "flex", justifyContent: "space-between", alignItems: "flex-start", px: 1.5}}>

            {/* ── Left column ─────────────────────────────────────────── */}
            <Box sx={{display: "flex", flexDirection: "column", flex: 1}}>

                {/* Row 1 — Greeting */}
                <Typography variant="h2">
                    <ShinyText
                        text={greeting}
                        speed={10}
                        delay={1}
                        color="#ffffff"
                        shineColor="#EAB308"
                        spread={120}
                        direction="left"
                        yoyo={false}
                        pauseOnHover={false}
                        disabled={false}
                    />
                </Typography>

                {/* Row 2 — Weather + location + forecast */}
                <Box sx={{display: "flex", alignItems: "center", gap: 2, flexWrap: "wrap"}}>
                    <WeatherInline
                        weather={weather}
                        live={live}
                        hour={hour}
                        iconBasePath={weatherIconBasePath}
                        feelsLike={feelsLike}
                    />
                    <Box sx={{width: "1px", height: 56, backgroundColor: C.border, flexShrink: 0}}/>
                    <Box sx={{display: "flex", alignItems: "center", gap: 0.5, maxWidth: 140}}>
                        <Place sx={{fontSize: 16, color: C.muted, flexShrink: 0}}/>
                        <Typography sx={{color: C.muted, fontSize: 13, lineHeight: 1.3}}>
                            {locationName || location}
                        </Typography>
                    </Box>
                    {forecast?.length > 0 && (
                        <>
                            <Box sx={{width: "1px", height: 56, backgroundColor: C.border, flexShrink: 0}}/>
                            <ForecastStrip days={forecast}/>
                        </>
                    )}
                </Box>
            </Box>

            {/* ── Right column (automation pills + alerts) ── */}
            <Box sx={{display: "flex", flexDirection: "column", alignItems: "flex-end", gap: 1, width: "25%"}}>
                {(chips.length > 0 || automationSummary) && (
                    <Box sx={{display: "flex", gap: 0.8, flexWrap: "wrap", justifyContent: "flex-end"}}>
                        <AutomationSummaryChips summary={automationSummary}/>
                    </Box>
                )}
                {alert && (
                    <Chip
                        variant="outlined"
                        label={"⚠ " + alert}
                        sx={{
                            fontSize: 14,
                            color: alertColor,
                            borderColor: withAlpha(alertColor ?? "#8a8a8e", 0.5),
                            fontWeight: 500,
                            letterSpacing: "0.01em",
                        }}
                    />
                )}
                {alertMsg && (
                    <Box sx={{display: "flex", alignItems: "center", gap: 1}}>
                        <Chip label={alertMsg}/>
                    </Box>
                )}
            </Box>
        </Box>
    );
}

// ─── Sparkline ────────────────────────────────────────────────────────────────
function Sparkline({data = [], color = "#a0a0a0", height = 18}) {
    const uid = useId().replace(/:/g, "");
    if (!data || data.length < 2) return null;

    const min = Math.min(...data);
    const max = Math.max(...data);
    const range = max - min || 1;

    const W = 100;
    const H = height;
    const pad = 3; // keep the stroke away from the edges

    const points = data.map((v, i) => {
        const x = (i / (data.length - 1)) * W;
        const y = pad + (H - pad * 2) - ((v - min) / range) * (H - pad * 2);
        return [x, y];
    });

    const polyline = points.map(p => p.join(",")).join(" ");
    const areaPath = [
        `M ${points[0].join(",")}`,
        ...points.slice(1).map(p => `L ${p.join(",")}`),
        `L ${W},${H}`,
        `L 0,${H}`,
        "Z",
    ].join(" ");
    const last = points[points.length - 1];
    const gradientId = `spark-${uid}`;

    return (
        <svg
            width="100%"
            height={H}
            viewBox={`0 0 ${W} ${H}`}
            preserveAspectRatio="none"
            style={{display: "block", overflow: "hidden", borderRadius: "0px 0px 10px 10px"}}
        >
            <defs>
                <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
                    <stop offset="0%" stopColor={color} stopOpacity="0.45"/>
                    <stop offset="100%" stopColor={color} stopOpacity="0.02"/>
                </linearGradient>
            </defs>
            <path d={areaPath} fill={`url(#${gradientId})`}/>
            <polyline
                points={polyline}
                fill="none"
                stroke={color}
                strokeWidth="1.5"
                strokeLinecap="round"
                strokeLinejoin="round"
                vectorEffect="non-scaling-stroke"
            />
            <circle cx={last[0]} cy={last[1]} r="1.6" fill={color} vectorEffect="non-scaling-stroke"/>
        </svg>
    );
}

// ─── StatsRow ─────────────────────────────────────────────────────────────────
const TREND_ICON = {
    up: <TrendingUp sx={{fontSize: 15}}/>,
    down: <TrendingDown sx={{fontSize: 15}}/>,
    flat: <TrendingFlat sx={{fontSize: 15}}/>,
};

function StatTile({s}) {
    const hasSpark = s.history && s.history.length >= 5;
    const trend = hasSpark ? trendOf(s.history) : null;
    const min = hasSpark ? Math.min(...s.history) : null;
    const max = hasSpark ? Math.max(...s.history) : null;
    const avg = hasSpark ? s.history.reduce((a, b) => a + b, 0) / s.history.length : null;
    const fmtN = n => (Math.abs(n) >= 100 ? Math.round(n) : Number(n.toFixed(1)));
    const accent = s.status?.color ?? s.sparkColor ?? C.muted;

    const tile = (
        <Box
            sx={{
                position: "relative",
                display: "flex",
                flexDirection: "column",
                justifyContent: "space-between",
                borderRadius: "12px",
                overflow: "hidden",
                backgroundColor: "rgb(255 255 255 / 0.02)",
                border: `1px solid ${C.border}`,
                transition: "border-color .2s ease, transform .2s ease",
                // "&:hover": {borderColor: withAlpha(accent, 0.6), transform: "translateY(-1px)"},
                // thin accent bar on the left edge
                // "&::before": {
                //     content: '""',
                //     position: "absolute",
                //     left: 0, top: 10, bottom: 10, width: 3,
                //     borderRadius: "0 3px 3px 0",
                //     backgroundColor: accent,
                //     opacity: s.status ? 0.9 : 0.35,
                // },
            }}
        >
            <Box sx={{px: 1.5, pt: 1.1, pb: 2.3}}>
                {/* label + status */}
                <Box sx={{display: "flex", alignItems: "center", justifyContent: "space-between", gap: 1}}>
                    <Box sx={{display: "flex", alignItems: "center", gap: 0.6, minWidth: 0}}>
                        {s.icon && React.cloneElement(s.icon, {sx: {fontSize: 16, color: s.iconColor ?? C.muted}})}
                        <Typography sx={{color: C.muted, lineHeight: 1, fontSize: 13, whiteSpace: "nowrap"}}>
                            {s.label}
                        </Typography>
                    </Box>
                    {s.status && (
                        <Box sx={{
                            display: "flex", alignItems: "center", gap: 0.5,
                            px: 0.8, py: 0.25, borderRadius: "999px",
                            backgroundColor: withAlpha(s.status.color, 0.12),
                        }}>
                            <Box sx={{width: 6, height: 6, borderRadius: "50%", backgroundColor: s.status.color}}/>
                            <Typography sx={{fontSize: 11, fontWeight: 600, color: s.status.color, lineHeight: 1}}>
                                {s.status.label}
                            </Typography>
                        </Box>
                    )}
                </Box>

                {/* value + trend */}
                <Box sx={{display: "flex", alignItems: "baseline", justifyContent: "space-between", mt: 0.9}}>
                    <Box sx={{display: "flex", alignItems: "baseline", gap: 0.5}}>
                        <Typography sx={{fontSize: 26, fontWeight: 600, lineHeight: 1, letterSpacing: "-0.01em"}}>
                            {s.value}
                        </Typography>
                        {s.unit && (
                            <Typography sx={{fontSize: 12, color: C.muted, lineHeight: 1}}>{s.unit}</Typography>
                        )}
                    </Box>
                    {trend && (
                        <Box sx={{display: "flex", alignItems: "center", color: C.muted}}>
                            {TREND_ICON[trend]}
                        </Box>
                    )}
                </Box>

                {/* min / avg / max */}
                {/*{hasSpark && (*/}
                {/*    <Box sx={{display: "flex", gap: 1.2, mt: 0.8}}>*/}
                {/*        {[["min", min], ["avg", avg], ["max", max]].map(([k, v]) => (*/}
                {/*            <Typography key={k} sx={{fontSize: 11, color: C.dim, lineHeight: 1}}>*/}
                {/*                {k} <Box component="span" sx={{color: C.muted}}>{fmtN(v)}</Box>*/}
                {/*            </Typography>*/}
                {/*        ))}*/}
                {/*    </Box>*/}
                {/*)}*/}
            </Box>

            <div style={{position: 'absolute', width: '100%', bottom: 0, opacity: '0.5'}}>
                {hasSpark && (
                    <Sparkline data={s.history} color={s.sparkColor ?? C.muted} height={30}/>
                )}
            </div>

        </Box>
    );

    return s.hint ? <Tooltip title={s.hint} placement="top" arrow>{tile}</Tooltip> : tile;
}

export function StatsRow({items}) {
    return (
        <Box
            sx={{
                display: "grid",
                gridTemplateColumns: "repeat(auto-fit, minmax(170px, 1fr))",
                gap: 1,
                px: 1.0,
                py: 0.8,
            }}
        >
            {items.map((s, i) => <StatTile key={i} s={s}/>)}
        </Box>
    );
}

// ─── WeatherCardV2 ────────────────────────────────────────────────────────────
/**
 * Drop-in replacement for <WeatherCard />.
 *
 * data.value:
 *   attributes, deviceIds, height, width
 *   apiBase          {string}  optional base URL for your Spring Boot server
 *   weatherRefreshMs {number}  how often to re-fetch outdoor weather (default: 12 min)
 *   topBarProps      {object}  static props for TopBar
 *   statsItemsFn     {fn}      optional (live, outdoor, getHistory) => StatsRow items[]
 *
 * Optional outdoor fields used if your API returns them (all safely ignored otherwise):
 *   apparentTemperature, humidity, windSpeed, uvIndex, pressure
 * Optional forecast field: precipitationProbability
 */
export const WeatherCardV2 = React.memo(({id, data, isConnectable, selected}) => {
    const {messages, alertMessages} = useDeviceLiveData();
    const {devices} = useCachedDevices();
    const {coords, error: geoError} = useGeolocation();
    const locationName = useLocationName(coords);
    const [dataPoint, setDatapoint] = useState({});
    const [mainDevice, setMainDevice] = useState("");
    const [otherDevice, setOtherDevice] = useState("");
    const [deviceList, setDeviceList] = useState([]);
    const [isModalOpen, setIsModalOpen] = useState(false);
    const [automationSummary, setAutomationSummary] = useState(null);
    const [lastUpdated, setLastUpdated] = useState(null);
    const now = useNow(15000);

    // Indoor sensor live data
    const [live, setLive] = useState({
        time: dayjs().format("HH:mm"),
        temp: null, humid: null, aqi: null,
        lux: null, co2: null, tvoc: null,
        ch2o: null, pm25: null,
        co2Status: null, eCo2: null,
        // secondary device (outdoor sensor)
        outTemp: null, outHumid: null, outLux: null,
    });

    // Outdoor weather from Open-Meteo via Spring Boot
    const [outdoor, setOutdoor] = useState(null);
    const [forecast, setForecast] = useState([]);
    const user = useMemo(() => JSON.parse(localStorage.getItem('user')), []);
    const {
        attributes,
        deviceIds,
        height,
        width,
        apiBase = "",
        weatherRefreshMs = 12 * 60 * 1000,
        topBarProps = {
            userName: user?.firstName,
            userRoom: "Living room",
            alarm: "08:00",
            notifications: 6,
            scenes: 4,
            occupancy: 2,
            location: "Home",
            homeStats: {
                lightsOn: 3,
                windowsOpen: 1,
                security: "Armed home",
                doorLocked: false,
            },
        },
        statsItemsFn,
    } = data.value;

    // ── Fetch outdoor weather on mount + on interval ───────────────────────
    useEffect(() => {
        if (!coords) return;
        const {latitude, longitude} = coords;
        fetchWeatherForecast(latitude, longitude)
            .then(setForecast)
            .catch(() => setForecast([]));
        const fetch_ = () => {
            fetchOutdoorWeather(latitude, longitude)
                .then(setOutdoor)
                .catch(err => console.warn("Outdoor weather fetch failed:", err));
        };

        fetch_();
        const timer = setInterval(fetch_, weatherRefreshMs);
        return () => clearInterval(timer);
    }, [apiBase, weatherRefreshMs, coords]);

    // ── Bootstrap indoor devices ───────────────────────────────────────────
    useEffect(() => {
        if (!attributes || !deviceIds?.length) return;
        const co2Devices = getDevicesWithCO2(attributes);
        if (!co2Devices.length) return;

        const main = co2Devices[0];
        const other = deviceIds.filter(d => d !== main);
        setMainDevice(main);
        if (other.length) setOtherDevice(other[0]);

        getRecentDeviceData(deviceIds).then(res => {
            setDatapoint(res);
            applyMainData(main, res[main] ?? {});
            if (other.length) applyOutdoorSensor(other[0], res[other[0]] ?? {});
        });
    }, [attributes, deviceIds]);

    // ── Live WebSocket ─────────────────────────────────────────────────────
    useEffect(() => {
        if (!messages?.data || !messages.deviceId) return;
        const {deviceId} = messages;
        if (!deviceIds?.includes(deviceId)) return;

        const attrs = attributes?.[deviceId];
        if (!Array.isArray(attrs)) return;

        const allData = attrs.reduce((acc, m) => {
            if (messages.data[m.key] !== undefined) acc[m.key] = messages.data[m.key];
            return acc;
        }, {});

        setDatapoint(prev => ({...prev, [deviceId]: {...(prev[deviceId] ?? {}), ...allData}}));

        if (deviceId === mainDevice) applyMainData(deviceId, allData);
        else applyOutdoorSensor(deviceId, allData);
    }, [messages, attributes, deviceIds, mainDevice]);

    // ── History buffer: keeps last 20 min of readings per metric ───────────
    const HISTORY_WINDOW_MS = 20 * 60 * 1000;

    const historyRef = useRef({
        temp: [], humid: [], aqi: [], co2: [],
        eCo2: [], ch2o: [], tvoc: [], lux: [],
    });

    /** Append a new value and evict entries older than the window */
    function pushHistory(key, value) {
        if (value == null) return;
        const nowTs = Date.now();
        const cutoff = nowTs - HISTORY_WINDOW_MS;
        const buf = historyRef.current[key] ?? [];
        buf.push({ts: nowTs, value});
        historyRef.current[key] = buf.filter(e => e.ts >= cutoff);
    }

    /** Return just the numeric values in chronological order */
    function getHistory(key) {
        return (historyRef.current[key] ?? []).map(e => e.value);
    }

    function applyMainData(_, d) {
        const next = {
            time: dayjs().format("HH:mm"),
            temp: d.temp ?? 0,
            humid: d.humid ?? 0,
            aqi: d.aqi ?? 0,
            lux: d.lux ?? 0,
            co2: d.s_co2 ?? 0,
            tvoc: d.tvoc ?? 0,
            ch2o: d.ch2o ?? 0,
            pm25: d.pm25 ?? 0,
            eCo2: d.co2 ?? 0,
            ch2oStatus: d.ch2oStatus ?? "",
        };

        pushHistory("temp", next.temp);
        pushHistory("humid", next.humid);
        pushHistory("aqi", next.aqi);
        pushHistory("co2", next.co2);
        pushHistory("eCo2", next.eCo2);
        pushHistory("ch2o", next.ch2o);
        pushHistory("tvoc", next.tvoc);
        pushHistory("lux", next.lux);

        setLive(prev => ({...prev, ...next}));
        setLastUpdated(Date.now());
    }

    function applyOutdoorSensor(_, d) {
        setLive(prev => ({
            ...prev,
            outTemp: d.temp ?? prev.outTemp,
            outHumid: d.humid ?? prev.outHumid,
            outLux: d.lux ?? prev.outLux,
        }));
        setLastUpdated(Date.now());
    }

    useEffect(() => {
        if (deviceIds && devices) {
            setDeviceList(devices.filter(d => deviceIds.includes(d.id)));
        }
    }, [devices, deviceIds]);
    useEffect(() => {
        getAutomationAnalyticsSummary()
            .then(setAutomationSummary)
            .catch(() => setAutomationSummary(null));
    }, []);

    // ── Build weather prop for TopBar ──────────────────────────────────────
    const weatherForTopBar = outdoor
        ? {
            ...outdoor,
            label: outdoor.conditionLabel,
            temp: `${outdoor.temperature.toFixed(1)}°C`,
            conditionLabel: outdoor.conditionLabel,
            temperature: outdoor.temperature,
        }
        : live.temp != null
            ? {label: live.temp >= 30 ? "Sunny" : live.temp >= 20 ? "Partly cloudy" : "Cloudy", temp: `${live.temp}°C`}
            : topBarProps.weather;

    const mergedHomeStats = {...topBarProps.homeStats};

    // ── StatsRow items ─────────────────────────────────────────────────────
    const val = v => (v != null ? v : "—");
    const dp = dewPoint(live.temp, live.humid);

    const liveStatsItems = statsItemsFn
        ? statsItemsFn(live, outdoor, getHistory)
        : [
            {
                icon: <DeviceThermostat/>, iconColor: C.yellow,
                label: "Temperature", value: val(live.temp), unit: "°C",
                history: getHistory("temp"), sparkColor: C.yellow,
                status: statusFns.temp(live.temp),
                hint: "Comfort band: 18–27 °C",
            },
            {
                icon: <OpacityIcon/>, iconColor: "#5ab4d6",
                label: "Humidity", value: val(live.humid), unit: "%",
                history: getHistory("humid"), sparkColor: "#5ab4d6",
                status: statusFns.humid(live.humid),
                hint: "Ideal indoor range: 30–60 %",
            },
            {
                icon: <WaterDrop/>, iconColor: "#5ab4d6",
                label: "Dew point", value: dp != null ? dp.toFixed(1) : "—", unit: "°C",
                sparkColor: "#5ab4d6",
                status: dewComfort(dp),
                hint: "Calculated from temperature & humidity — how muggy the air feels",
            },
            {
                icon: <AirIcon/>, iconColor: C.yellow,
                label: "AQI", value: val(live.aqi),
                history: getHistory("aqi"), sparkColor: C.yellow,
                status: statusFns.aqi(live.aqi),
                hint: "0–50 good · 51–100 moderate · 100+ unhealthy",
            },
            {
                icon: <Co2Icon/>,
                label: "CO₂", value: val(live.co2), unit: "ppm",
                history: getHistory("co2"), sparkColor: C.muted,
                status: statusFns.co2(live.co2),
                hint: "Below 800 ppm is fresh; above 1200 ppm, open a window",
            },
            // {
            //     icon: <Co2Icon/>,
            //     label: "eCO₂", value: val(live.eCo2), unit: "ppm",
            //     history: getHistory("eCo2"), sparkColor: C.muted,
            //     status: statusFns.eCo2(live.eCo2),
            //     hint: "Estimated CO₂ derived from VOC readings",
            // },
            {
                icon: <GasMeterIcon/>,
                label: "CH₂O", value: val(live.ch2o), unit: "ppb",
                history: getHistory("ch2o"), sparkColor: C.muted,
                status: statusFns.ch2o(live.ch2o),
                hint: "Formaldehyde",
            },
            {
                icon: <ScienceIcon/>,
                label: "TVOC", value: val(live.tvoc), unit: "mg/m³",
                history: getHistory("tvoc"), sparkColor: C.muted,
                status: statusFns.tvoc(live.tvoc),
                hint: "Total volatile organic compounds",
            },
            // {
            //     icon: <Lightbulb/>, iconColor: C.yellow,
            //     label: "Light", value: val(live.lux), unit: "lux",
            //     history: getHistory("lux"), sparkColor: C.yellow,
            //     status: statusFns.lux(live.lux),
            // },
        ];

    const cardRef = useRef(null);
    useCardGlowEffect(cardRef, true);
    return (
        <Card
            ref={cardRef}
            className="card-glow-container"
            variant="elevated"
            sx={{
                background: 'transparent',
                backgroundColor: 'rgb(0 0 0 / 0%)',
                borderRadius: '10px',
                width,
                backdropFilter: "blur(4px)",
                padding: '12px',
                height,
                pt: 1.4,
                overflowY: "auto",
            }}
        >
            <div className="card-glow"/>
            {isModalOpen && (
                <CustomModal
                    map={null}
                    isOpen={isModalOpen}
                    messages={messages}
                    onClose={() => setIsModalOpen(false)}
                    devices={deviceList}
                    version="v2"
                />
            )}

            <TopBar
                alertMessage={alertMessages}
                userName={topBarProps.userName}
                avatarLetter={topBarProps.avatarLetter}
                avatarColor={topBarProps.avatarColor}
                userRoom={topBarProps.userRoom}
                time={live.time}
                weather={weatherForTopBar}
                homeStats={mergedHomeStats}
                alarm={topBarProps.alarm}
                notifications={topBarProps.notifications}
                scenes={topBarProps.scenes}
                occupancy={topBarProps.occupancy}
                location={topBarProps.location}
                live={live}
                outdoor={outdoor}
                automationSummary={automationSummary}
                forecast={forecast}
                locationName={locationName}
            />

            <InsightsRow
                live={live}
                outdoor={outdoor}
                locationName={locationName}
                lastUpdated={lastUpdated}
                now={now}
            />

            <StatsRow items={liveStatsItems}/>
        </Card>
    );
});