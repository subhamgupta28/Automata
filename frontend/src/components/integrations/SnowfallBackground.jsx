import React, {useEffect, useRef} from "react";
import {getGrainTile, noise} from "./snowTexture.js";

const AREA_PER_FLAKE = 2400;  // px² per flake in the heaviest snowfall
const GROUND_DEPTH = 60;      // px
const GROUND_FILL_SECONDS = 240; // at medium snowfall
const COLUMN = 6;             // px between ground height samples

// Kept outside React so the snowbank survives remounts.
let ground = [];

const random = (min, max) => min + Math.random() * (max - min);

// Small irregular clumps of grains, drawn once and reused.
const makeSprites = () => Array.from({length: 8}, () => {
    const sprite = document.createElement("canvas");
    sprite.width = sprite.height = 16;
    const ctx = sprite.getContext("2d");
    for (let i = 0; i < 26; i++) {
        const angle = Math.random() * Math.PI * 2;
        const distance = Math.random() ** 1.4 * 6;
        ctx.fillStyle = `rgba(240,247,255,${random(0.35, 1)})`;
        ctx.beginPath();
        ctx.arc(8 + Math.cos(angle) * distance, 8 + Math.sin(angle) * distance,
            random(0.6, 1.8), 0, Math.PI * 2);
        ctx.fill();
    }
    return sprite;
});

const createFlake = (width, height, y) => {
    const depth = Math.random(); // 0 = far away, 1 = close
    return {
        x: Math.random() * width,
        y,
        size: 2.5 + depth ** 3 * 7.5,
        speed: (22 + depth * 55) * random(0.8, 1.25),
        sway: random(4, 22),
        phase: random(0, Math.PI * 2),
        alpha: 0.35 + depth * 0.6,
        sprite: Math.floor(Math.random() * 8),
    };
};

// Drop snow on random spots, then let steep bumps slide into their neighbours.
const pileUp = (amount) => {
    const count = ground.length;
    let drops = amount;
    while (drops > 0) {
        if (Math.random() < drops) {
            const i = Math.floor(Math.random() * count);
            for (let o = -4; o <= 4; o++) {
                const j = i + o;
                if (j < 0 || j >= count) continue;
                const limit = GROUND_DEPTH * (0.7 + 0.2 * Math.sin(j * 0.045) + 0.1 * Math.sin(j * 0.17));
                ground[j] = Math.min(limit, ground[j] + (5 - Math.abs(o)) / 12);
            }
        }
        drops -= 1;
    }
    for (let i = 1; i < count - 1; i++) {
        ground[i] += ((ground[i - 1] + ground[i + 1]) / 2 - ground[i]) * 0.08;
    }
};

const SnowfallBackground = () => {
    const canvasRef = useRef(null);

    useEffect(() => {
        const canvas = canvasRef.current;
        const ctx = canvas.getContext("2d");
        const bank = document.createElement("canvas");
        const bankCtx = bank.getContext("2d");
        const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
        const sprites = makeSprites();
        const grain = ctx.createPattern(getGrainTile(), "repeat");

        let flakes = [];
        let maxFlakes = 0;
        let frame;
        let last = performance.now();
        let sinceBankPaint = 0;

        // Snowfall strength (0..1) and wind angle each drift towards a random target.
        let intensity = 0.4, targetIntensity = 0.4, nextIntensity = 0;
        let angle = 0, targetAngle = 0, nextAngle = 0;

        const paintBank = () => {
            const {width, height} = bank;
            const step = width / (ground.length - 1);
            bankCtx.clearRect(0, 0, width, height);

            bankCtx.beginPath();
            bankCtx.moveTo(0, height);
            ground.forEach((h, i) => {
                const rough = Math.min(1, h / 4);
                bankCtx.lineTo(i * step, height - h - (noise(i) - 0.5) * 3 * rough);
            });
            bankCtx.lineTo(width, height);
            bankCtx.fillStyle = grain;
            bankCtx.fill();

            // Shade the lower part, only where there is snow.
            const shade = bankCtx.createLinearGradient(0, height - GROUND_DEPTH, 0, height);
            shade.addColorStop(0, "rgba(70,100,140,0)");
            shade.addColorStop(1, "rgb(220 220 220 / 0.55)");
            bankCtx.globalCompositeOperation = "source-atop";
            bankCtx.fillStyle = shade;
            bankCtx.fillRect(0, 0, width, height);
            bankCtx.globalCompositeOperation = "source-over";

            // Loose grains scattered just above the surface.
            bankCtx.fillStyle = "#f4f8ff";
            ground.forEach((h, i) => {
                if (h < 2) return;
                for (let k = 0; k < 3; k++) {
                    const n = i * 3 + k;
                    bankCtx.fillRect(i * step + noise(n + 7) * step, height - h - noise(n + 13) * 4, 1.5, 1.5);
                }
            });
        };

        const draw = (now) => {
            // Capped so nothing jumps after the tab has been in the background.
            const dt = Math.min((now - last) / 1000, 0.05);
            last = now;
            const {width, height} = canvas;

            if (now > nextIntensity) {
                // Alternate between lulls and flurries so the change is noticeable.
                targetIntensity = targetIntensity > 0.5 ? random(0.08, 0.35) : random(0.6, 1);
                nextIntensity = now + random(10000, 25000);
            }
            if (now > nextAngle) {
                targetAngle = random(-0.75, 0.75); // radians, about 43° either way
                nextAngle = now + random(15000, 30000);
            }
            intensity += (targetIntensity - intensity) * dt * 0.35;
            angle += (targetAngle - angle) * dt * 0.5;

            const wind = Math.tan(angle);
            const pace = 0.7 + intensity * 0.8; // heavier snow also falls faster

            ctx.fillStyle = "#161616";
            ctx.fillRect(0, 0, width, height);

            const wanted = Math.round(maxFlakes * intensity);
            for (let i = 0; i < 4 && flakes.length < wanted; i++) {
                flakes.push(createFlake(width, height, -random(0, height * 0.3)));
            }

            for (let i = flakes.length - 1; i >= 0; i--) {
                const f = flakes[i];
                const fall = f.speed * pace * dt;
                f.y += fall;
                f.x += fall * wind + Math.sin(now / 1100 + f.phase) * f.sway * dt;
                f.x = (f.x + width) % width;

                const column = Math.round(f.x / width * (ground.length - 1));
                if (f.y > height - ground[column]) {
                    // Surplus flakes aren't replaced, so the snowfall thins out naturally.
                    if (flakes.length > wanted) flakes.splice(i, 1);
                    else Object.assign(f, createFlake(width, height, -f.size));
                    continue;
                }

                ctx.globalAlpha = f.alpha;
                ctx.drawImage(sprites[f.sprite], f.x - f.size / 2, f.y - f.size / 2, f.size, f.size);
            }
            ctx.globalAlpha = 1;

            pileUp(ground.length * GROUND_DEPTH * 0.6 / GROUND_FILL_SECONDS * (intensity / 0.5) * dt);
            sinceBankPaint += dt;
            if (sinceBankPaint > 0.2) {
                paintBank();
                sinceBankPaint = 0;
            }
            ctx.drawImage(bank, 0, height - bank.height);

            if (!reducedMotion) frame = requestAnimationFrame(draw);
        };

        const resize = () => {
            cancelAnimationFrame(frame);
            canvas.width = bank.width = window.innerWidth;
            canvas.height = window.innerHeight;
            bank.height = GROUND_DEPTH + 10;

            const count = Math.max(2, Math.ceil(canvas.width / COLUMN));
            const old = ground;
            ground = Array.from({length: count}, (_, i) =>
                old.length ? old[Math.round(i * (old.length - 1) / (count - 1))] : 0);

            maxFlakes = Math.round(canvas.width * canvas.height / AREA_PER_FLAKE);
            flakes = Array.from({length: Math.round(maxFlakes * intensity)},
                () => createFlake(canvas.width, canvas.height, random(0, canvas.height)));
            paintBank();
            draw(performance.now());
        };

        resize();
        window.addEventListener("resize", resize);

        return () => {
            cancelAnimationFrame(frame);
            window.removeEventListener("resize", resize);
        };
    }, []);

    return (
        <canvas
            ref={canvasRef}
            aria-hidden="true"
            style={{
                position: "absolute",
                inset: 0,
                width: "100%",
                height: "100dvh",
                pointerEvents: "none",
            }}
        />
    );
};

export default SnowfallBackground;
