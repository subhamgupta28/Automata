package dev.automata.automata.modules;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * Reads system metrics from a locally running Prometheus Node Exporter instance.
 * Node Exporter must be running on port 9100 of the host machine.
 * <p>
 * Supported boards:
 * - Radxa Cubie A7S (Allwinner A733): cpub/cpul_thermal_zone, gpu/ddr/skin zones,
 * NVMe temp from the textfile collector
 * - Raspberry Pi 5: cpu-thermal zone, nvme hwmon, ADC board temp
 */
@Slf4j
@Component
public class NodeExporterClient {

    // Textfile NVMe metrics older than this are ignored
    private static final long NVME_STALE_AFTER_SECONDS = 300;

    // In Docker: use host.docker.internal or host LAN IP
    // On host directly: use localhost
    @Value("${node.exporter.url:http://localhost:9100/metrics}")
    private String nodeExporterUrl;

    private final RestTemplate restTemplate = new RestTemplate();

    public Map<String, Object> collectMetrics() {
        var result = new HashMap<String, Object>();
        try {
            String raw = restTemplate.getForObject(nodeExporterUrl, String.class);
            if (raw == null) {
                log.warn("NodeExporterClient: empty response from {}", nodeExporterUrl);
                return result;
            }

            // Accumulators
            double cpuFreqSum = 0;
            int cpuFreqCount = 0;
            long diskTotalBytes = 0;
            long diskAvailBytes = 0;
            long diskFreeBytes = 0;
            long memTotalBytes = 0;
            long memAvailableBytes = 0;
            double cpuIdleTotal = 0;
            double cpuTotalTotal = 0;
            Double nvmeHwmon = null;
            Double nvmeTextfile = null;
            Double nvmeFileMtime = null;

            for (String line : raw.split("\n")) {
                if (line.startsWith("#")) continue;

                // ── CPU Temperature ───────────────────────────────────────────
                // Radxa: big cores (primary)
                if (line.startsWith("node_thermal_zone_temp{type=\"cpub_thermal_zone\"")) {
                    result.put("cpu_temp", String.format("%.1f", parseValue(line)));
                    result.put("cpu_temp_big", String.format("%.1f", parseValue(line)));
                }
                // Radxa: little cores
                if (line.startsWith("node_thermal_zone_temp{type=\"cpul_thermal_zone\"")) {
                    result.put("cpu_temp_little", String.format("%.1f", parseValue(line)));
                }
                // RPi5: single CPU thermal zone
                if (line.startsWith("node_thermal_zone_temp{type=\"cpu-thermal\"")) {
                    result.put("cpu_temp", String.format("%.1f", parseValue(line)));
                }

                // ── Other Thermal Zones (Radxa) ───────────────────────────────
                if (line.startsWith("node_thermal_zone_temp{type=\"gpu_thermal_zone\"")) {
                    result.put("gpu_temp", String.format("%.1f", parseValue(line)));
                }
                if (line.startsWith("node_thermal_zone_temp{type=\"ddr_thermal_zone\"")) {
                    result.put("ddr_temp", String.format("%.1f", parseValue(line)));
                }
                if (line.startsWith("node_thermal_zone_temp{type=\"skin_zone\"")) {
                    result.put("board_temp", String.format("%.1f", parseValue(line)));
                }

                // ── hwmon Temps ───────────────────────────────────────────────
                // RPi5: NVMe composite temperature (temp1); first drive wins
                if (nvmeHwmon == null && line.startsWith("node_hwmon_temp_celsius{")) {
                    String chip = extractLabel(line, "chip");
                    if (chip != null && chip.startsWith("nvme")
                            && "temp1".equals(extractLabel(line, "sensor"))) {
                        nvmeHwmon = parseValue(line);
                    }
                }
                // RPi5: ADC/board temp
                if (line.startsWith("node_hwmon_temp_celsius{chip=\"1000120000_pcie_1f000c8000_adc\"")) {
                    result.put("board_temp", String.format("%.1f", parseValue(line)));
                }

                // ── NVMe SMART (from textfile collector script) ───────────────
                if (line.startsWith("node_textfile_mtime_seconds{") && line.contains("nvme_smart.prom")) {
                    nvmeFileMtime = parseValue(line);
                }
                if (nvmeTextfile == null
                        && (line.startsWith("nvme_temperature_celsius ")
                        || line.startsWith("nvme_temperature_celsius{"))) {
                    double t = parseValue(line);
                    nvmeTextfile = t > 200 ? t - 273.15 : t; // convert if actually Kelvin
                }
                if (line.startsWith("nvme_available_spare_percent ")) {
                    result.put("nvme_spare", (int) parseValue(line));
                }
                if (line.startsWith("nvme_percentage_used ")) {
                    result.put("nvme_wear", (int) parseValue(line));
                }
                if (line.startsWith("nvme_critical_warning ")) {
                    result.put("nvme_warning", parseValue(line) == 0 ? "OK" : "⚠ WARNING");
                }
                if (line.startsWith("nvme_unsafe_shutdowns_total ")) {
                    result.put("nvme_unsafe_shutdowns", (long) parseValue(line));
                }
                if (line.startsWith("nvme_media_errors_total ")) {
                    result.put("nvme_media_errors", (long) parseValue(line));
                }
                if (line.startsWith("nvme_power_on_hours ")) {
                    result.put("nvme_power_on_hours", (long) parseValue(line));
                }

                // ── CPU Frequency ─────────────────────────────────────────────
                // Average across all scaling cores
                if (line.startsWith("node_cpu_scaling_frequency_hertz{")) {
                    double hz = parseValue(line);
                    cpuFreqSum += hz;
                    cpuFreqCount++;
                }

                // ── Memory ────────────────────────────────────────────────────
                if (line.startsWith("node_memory_MemTotal_bytes ")) {
                    memTotalBytes = (long) parseValue(line);
                    result.put("totalMemory", formatBytes(memTotalBytes));
                }
                if (line.startsWith("node_memory_MemAvailable_bytes ")) {
                    memAvailableBytes = (long) parseValue(line);
                    result.put("availableMemory", formatBytes(memAvailableBytes));
                }
                if (line.startsWith("node_memory_MemFree_bytes ")) {
                    result.put("freeMemory", formatBytes((long) parseValue(line)));
                }
                if (line.startsWith("node_memory_Cached_bytes ")) {
                    result.put("cachedMemory", formatBytes((long) parseValue(line)));
                }

                // ── Disk (root filesystem) ────────────────────────────────────
                if (line.startsWith("node_filesystem_size_bytes{") && line.contains("mountpoint=\"/\"")) {
                    diskTotalBytes = (long) parseValue(line);
                    result.put("diskTotal", formatBytes(diskTotalBytes));
                }
                if (line.startsWith("node_filesystem_avail_bytes{") && line.contains("mountpoint=\"/\"")) {
                    diskAvailBytes = (long) parseValue(line);
                    result.put("diskFree", formatBytes(diskAvailBytes));
                }
                if (line.startsWith("node_filesystem_free_bytes{") && line.contains("mountpoint=\"/\"")) {
                    diskFreeBytes = (long) parseValue(line);
                }

                // ── Uptime ────────────────────────────────────────────────────
                if (line.startsWith("node_boot_time_seconds ")) {
                    long bootTime = (long) parseValue(line);
                    long uptimeSec = System.currentTimeMillis() / 1000 - bootTime;
                    long hours = uptimeSec / 3600;
                    long minutes = (uptimeSec % 3600) / 60;
                    result.put("uptime", hours + "h " + minutes + "m");
                }

                // ── CPU Usage ─────────────────────────────────────────────────
                if (line.startsWith("node_cpu_seconds_total{")) {
                    double val = parseValue(line);
                    cpuTotalTotal += val;
                    if (line.contains("mode=\"idle\"")) {
                        cpuIdleTotal += val;
                    }
                }

                // ── Network ───────────────────────────────────────────────────
                if (line.startsWith("node_network_receive_bytes_total{") && line.contains("device=\"eth0\"")) {
                    result.put("netRxBytes", formatBytes((long) parseValue(line)));
                }
                if (line.startsWith("node_network_transmit_bytes_total{") && line.contains("device=\"eth0\"")) {
                    result.put("netTxBytes", formatBytes((long) parseValue(line)));
                }
            }

            // ── Post-processing ───────────────────────────────────────────────

            // Drop textfile-based NVMe values if the file has stopped updating.
            // Must run before nvme_temp is set, so a live hwmon reading is kept.
            if (nvmeFileMtime != null) {
                double ageSec = System.currentTimeMillis() / 1000.0 - nvmeFileMtime;
                if (ageSec > NVME_STALE_AFTER_SECONDS) {
                    log.warn("NodeExporterClient: NVMe textfile metrics are stale ({} s old)", (long) ageSec);
                    result.keySet().removeIf(k -> k.startsWith("nvme_"));
                    nvmeTextfile = null;
                }
            }

            // NVMe temperature: prefer the live kernel reading over the textfile script
            Double nvmeTemp = nvmeHwmon != null ? nvmeHwmon : nvmeTextfile;
            if (nvmeTemp != null) {
                result.put("nvme_temp", String.format("%.1f", nvmeTemp));
            }

            // CPU frequency average across all cores
            if (cpuFreqCount > 0) {
                result.put("cpuFreq", String.format("%.0f", (cpuFreqSum / cpuFreqCount) / 1_000_000));
            }

            // Memory usage percent
            if (memTotalBytes > 0 && memAvailableBytes > 0) {
                double usedPct = 100.0 * (memTotalBytes - memAvailableBytes) / memTotalBytes;
                result.put("memoryUsagePercent", String.format("%.2f", usedPct));
                result.put("usedMemory", formatBytes(memTotalBytes - memAvailableBytes));
            }

            // Disk usage percent
            if (diskTotalBytes > 0 && diskFreeBytes > 0) {
                long usedBytes = diskTotalBytes - diskFreeBytes;
                double usedPct = 100.0 * usedBytes / diskTotalBytes;
                result.put("diskUsagePercent", String.format("%.2f", usedPct));
                result.put("diskUsed", formatBytes(usedBytes));
            }

            // CPU usage percent (average since boot)
            if (cpuTotalTotal > 0) {
                double usagePct = 100.0 * (1.0 - cpuIdleTotal / cpuTotalTotal);
                result.put("cpuUsagePercent", String.format("%.2f", usagePct));
            }

            log.debug("NodeExporterClient: collected {} metrics", result.size());

        } catch (Exception e) {
            log.error("NodeExporterClient: failed to fetch metrics from {}", nodeExporterUrl, e);
        }
        return result;
    }

    private String extractLabel(String line, String labelName) {
        String search = labelName + "=\"";
        int start = line.indexOf(search);
        if (start == -1) return null;
        start += search.length();
        int end = line.indexOf("\"", start);
        if (end == -1) return null;
        return line.substring(start, end);
    }

    private double parseValue(String line) {
        String[] parts = line.trim().split("\\s+");
        if (parts.length >= 2) {
            try {
                return Double.parseDouble(parts[parts.length - 1]);
            } catch (NumberFormatException ignored) {
            }
        }
        return 0.0;
    }

    private Long formatBytes(long bytes) {
        if (bytes <= 0) return 0L;
        if (bytes < 1024) return bytes;
        int exp = (int) (Math.log(bytes) / Math.log(1024));
        return (long) (bytes / Math.pow(1024, exp));
    }
}