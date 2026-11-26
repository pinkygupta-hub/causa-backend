package com.causa.core.services.instana;

import com.causa.core.services.rules.Signal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Instana Signal Extractor - Integrates Instana MCP with Causa RuleEngine
 *
 * Extracts canonical signals from Instana observability data:
 * - Kubernetes events (OOMKilled, pod failures)
 * - JVM runtime snapshots (heap config, GC algorithm)
 * - Time-series metrics (memory trends, GC pauses)
 * - Service Golden Signals (throughput, latency, errors)
 * - Release markers (deployment correlation)
 *
 * GitHub Issue #228: Integrate Instana MCP With Causa
 * GitHub PR #229: Add Instana MCP diagnostic skill
 *
 * @since 0.0.7
 */
@Service
public class InstanaSignalExtractor {
  private final ObjectMapper objectMapper;

  public InstanaSignalExtractor(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  /**
   * Extract all relevant signals from Instana for a given pod
   *
   * @param diagnosticContext diagnostic context containing Instana sections
   * @return list of canonical signals for RuleEngine evaluation
   */
  public List<Signal> extractInstanaSignals(String diagnosticContext) {
    List<Signal> signals = new ArrayList<>();

    try {
      // 1. Extract from Instana K8s Events section (if present)
      extractKubernetesEventSignals(diagnosticContext, signals);

      // 2. Extract from Instana JVM Snapshot section (if present)
      extractJvmSnapshotSignals(diagnosticContext, signals);

      // 3. Extract from Instana time-series metrics (if present)
      extractTimeSeriesMetricsSignals(diagnosticContext, signals);

      // 4. Extract from Instana Golden Signals (if present)
      extractServiceMetricsSignals(diagnosticContext, signals);

      // 5. Extract from Instana releases (if present)
      extractReleaseSignals(diagnosticContext, signals);

    } catch (Exception e) {
      System.err.println("Error extracting Instana signals: " + e.getMessage());
      e.printStackTrace();
    }

    return signals;
  }

  /**
   * Extract signals from Instana K8s Events section
   *
   * Example section:
   * --- INSTANA_K8S_EVENTS ---
   * {
   *   "results": {
   *     "events": [
   *       {"problem": "OOMKilled", "detail": "..."}
   *     ]
   *   }
   * }
   */
  private void extractKubernetesEventSignals(String diagnosticContext, List<Signal> signals) {
    Optional<String> k8sEventsSection = extractSection(diagnosticContext, "INSTANA_K8S_EVENTS");
    if (!k8sEventsSection.isPresent()) {
      return;
    }

    try {
      JsonNode root = objectMapper.readTree(k8sEventsSection.get());
      JsonNode events = root.path("results").path("events");

      if (events.isArray() && events.size() > 0) {
        JsonNode firstEvent = events.get(0);

        // Extract TERMINATION_REASON
        String problem = firstEvent.path("problem").asText();
        if (!problem.isEmpty()) {
          signals.add(new Signal("terminationReason", problem));
        }

        // Extract ERROR_DETAIL
        String detail = firstEvent.path("detail").asText();
        if (!detail.isEmpty()) {
          signals.add(new Signal("errorDetail", detail));
        }

        // Try to extract exit code from various fields
        extractExitCode(firstEvent, signals);
      }
    } catch (Exception e) {
      System.err.println("Failed to extract K8s event signals: " + e.getMessage());
    }
  }

  /**
   * Extract exit code from Instana event (may be in multiple fields)
   */
  private void extractExitCode(JsonNode event, List<Signal> signals) {
    String[] fieldsToCheck = {
        event.path("problem").asText(),
        event.path("detail").asText(),
        event.path("message").asText(),
        event.path("probableCause").path("problemDescription").asText()
    };

    for (String field : fieldsToCheck) {
      if (field.contains("137")) {
        signals.add(new Signal("exitCode", 137));
        return;
      }
    }
  }

  /**
   * Extract signals from Instana JVM Snapshot section
   *
   * Example section:
   * --- INSTANA_JVM_SNAPSHOT ---
   * {
   *   "data": {
   *     "memory": {"max": 1528823808},
   *     "jvm": {"args": [...], "collectors": [...]}
   *   }
   * }
   */
  private void extractJvmSnapshotSignals(String diagnosticContext, List<Signal> signals) {
    Optional<String> jvmSection = extractSection(diagnosticContext, "INSTANA_JVM_SNAPSHOT");
    if (!jvmSection.isPresent()) {
      return;
    }

    try {
      JsonNode root = objectMapper.readTree(jvmSection.get());
      JsonNode data = root.path("data");

      // Extract HEAP_MAX_BYTES
      long maxHeap = data.path("memory").path("max").asLong(0);
      if (maxHeap > 0) {
        signals.add(new Signal("heapMaxBytes", maxHeap));
      }

      // Extract JVM_GC_ALGORITHM
      JsonNode collectors = data.path("jvm").path("collectors");
      if (collectors.isArray()) {
        List<String> collectorList = new ArrayList<>();
        collectors.forEach(c -> collectorList.add(c.asText()));
        if (!collectorList.isEmpty()) {
          signals.add(new Signal("jvmGcAlgorithm", collectorList.toString()));
        }
      }
    } catch (Exception e) {
      System.err.println("Failed to extract JVM snapshot signals: " + e.getMessage());
    }
  }

  /**
   * Extract signals from Instana time-series metrics section
   *
   * Example section:
   * --- INSTANA_JVM_METRICS ---
   * {
   *   "results": {
   *     "metrics": [
   *       {
   *         "timestamp": 1726920000000,
   *         "values": [
   *           {"metric": "memory.used", "value": 157286400}
   *         ]
   *       }
   *     ]
   *   }
   * }
   */
  private void extractTimeSeriesMetricsSignals(String diagnosticContext, List<Signal> signals) {
    Optional<String> metricsSection = extractSection(diagnosticContext, "INSTANA_JVM_METRICS");
    if (!metricsSection.isPresent()) {
      return;
    }

    try {
      JsonNode root = objectMapper.readTree(metricsSection.get());
      JsonNode metrics = root.path("results").path("metrics");

      if (metrics.isArray() && metrics.size() > 0) {
        // Extract memory values from first and last datapoints to detect trend
        long firstMemory = extractMemoryValue(metrics.get(0));
        long lastMemory = extractMemoryValue(metrics.get(metrics.size() - 1));

        if (lastMemory > firstMemory && firstMemory > 0) {
          signals.add(new Signal("memoryUtilizationTrend", "INCREASING"));
        }

        // Extract HEAP_USAGE_RATIO from last datapoint
        JsonNode lastMetric = metrics.get(metrics.size() - 1);
        JsonNode values = lastMetric.path("values");

        long used = 0, max = 0;
        for (JsonNode v : values) {
          String metricName = v.path("metric").asText();
          long value = v.path("value").asLong(0);

          if ("memory.used".equals(metricName)) {
            used = value;
          } else if ("memory.max".equals(metricName)) {
            max = value;
          }
        }

        if (max > 0 && used > 0) {
          double ratio = (double) used / max;
          signals.add(new Signal("heapUsageRatio", ratio));
        }
      }
    } catch (Exception e) {
      System.err.println("Failed to extract time-series metric signals: " + e.getMessage());
    }
  }

  /**
   * Extract memory.used value from a metrics entry
   */
  private long extractMemoryValue(JsonNode metricEntry) {
    JsonNode values = metricEntry.path("values");
    for (JsonNode v : values) {
      if ("memory.used".equals(v.path("metric").asText())) {
        return v.path("value").asLong(0);
      }
    }
    return 0;
  }

  /**
   * Extract signals from service Golden Signals section
   */
  private void extractServiceMetricsSignals(String diagnosticContext, List<Signal> signals) {
    Optional<String> goldenSection = extractSection(diagnosticContext, "INSTANA_GOLDEN_SIGNALS");
    if (!goldenSection.isPresent()) {
      return;
    }

    try {
      JsonNode root = objectMapper.readTree(goldenSection.get());

      // Extract error rate
      String errorRate = root.path("metrics_summary").path("error_rate").asText();
      if (!errorRate.isEmpty()) {
        signals.add(new Signal("serviceErrorRate", errorRate));
      }

      // Extract latency
      String latency = root.path("metrics_summary").path("latency_ms").asText();
      if (!latency.isEmpty()) {
        signals.add(new Signal("serviceLatencyMs", latency));
      }
    } catch (Exception e) {
      System.err.println("Failed to extract Golden Signals: " + e.getMessage());
    }
  }

  /**
   * Extract signals from release markers section
   */
  private void extractReleaseSignals(String diagnosticContext, List<Signal> signals) {
    Optional<String> releaseSection = extractSection(diagnosticContext, "INSTANA_RELEASES");
    if (!releaseSection.isPresent()) {
      return;
    }

    try {
      JsonNode root = objectMapper.readTree(releaseSection.get());
      JsonNode releases = root.path("releases");

      if (releases.isArray() && releases.size() > 0) {
        JsonNode firstRelease = releases.get(0);

        // Extract RELEASE_NAME
        String name = firstRelease.path("name").asText();
        if (!name.isEmpty()) {
          signals.add(new Signal("releaseName", name));
        }

        // Extract RELEASE_TIMESTAMP
        long timestamp = firstRelease.path("start").asLong(0);
        if (timestamp > 0) {
          signals.add(new Signal("releaseTimestamp", timestamp));
        }
      }
    } catch (Exception e) {
      System.err.println("Failed to extract release signals: " + e.getMessage());
    }
  }

  /**
   * Extract a section from diagnostic context
   * Example: extractSection(context, "INSTANA_K8S_EVENTS") returns JSON between markers
   */
  private Optional<String> extractSection(String diagnosticContext, String sectionName) {
    String startMarker = "--- " + sectionName + " ---";
    String endMarker = "---";

    int startIdx = diagnosticContext.indexOf(startMarker);
    if (startIdx == -1) {
      return Optional.empty();
    }

    startIdx += startMarker.length();
    int endIdx = diagnosticContext.indexOf(endMarker, startIdx);
    if (endIdx == -1) {
      endIdx = diagnosticContext.length();
    }

    return Optional.of(diagnosticContext.substring(startIdx, endIdx).trim());
  }
}
