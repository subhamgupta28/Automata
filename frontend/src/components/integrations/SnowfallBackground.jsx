import React, {useEffect, useRef} from "react";

// One flake per this many square pixels, so density looks the same on phones and desktops.
const AREA_PER_FLAKE = 6000;

const createFlake = (width, height, y = Math.random() * height) => {
    const depth = Math.random(); // 0 = far away, 1 = close
    return {
        x: Math.random() * width,
        y,
        radius: 0.6 + depth * depth * 2.4,
        speed: 18 + depth * 42, // px per second
        sway: 6 + Math.random() * 18,
        phase: Math.random() * Math.PI * 2,
        alpha: 0.3 + depth * 0.6,
    };
};

const SnowfallBackground = () => {
    const canvasRef = useRef(null);

    useEffect(() => {
        const canvas = canvasRef.current;
        const ctx = canvas.getContext("2d");
        const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
        let flakes = [];
        let frame;
        let last = performance.now();

        const draw = (now) => {
            // Capped so flakes don't jump after the tab has been in the background.
            const dt = Math.min((now - last) / 1000, 0.05);
            last = now;
            const {width, height} = canvas;
            const wind = Math.sin(now / 9000) * 14;

            ctx.fillStyle = "#161616";
            ctx.fillRect(0, 0, width, height);

            for (const f of flakes) {
                f.y += f.speed * dt;
                f.x += (wind * f.radius / 3 + Math.sin(now / 1400 + f.phase) * f.sway) * dt;
                if (f.y > height + f.radius) Object.assign(f, createFlake(width, height, -f.radius));
                f.x = (f.x + width) % width;

                ctx.beginPath();
                ctx.fillStyle = `rgba(235,244,255,${f.alpha})`;
                ctx.arc(f.x, f.y, f.radius, 0, Math.PI * 2);
                ctx.fill();
            }

            if (!reducedMotion) frame = requestAnimationFrame(draw);
        };

        const resize = () => {
            cancelAnimationFrame(frame);
            canvas.width = window.innerWidth;
            canvas.height = window.innerHeight;
            flakes = Array.from(
                {length: Math.round(canvas.width * canvas.height / AREA_PER_FLAKE)},
                () => createFlake(canvas.width, canvas.height)
            );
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
