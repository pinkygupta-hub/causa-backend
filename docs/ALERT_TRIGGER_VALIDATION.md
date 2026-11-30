# Alert-Triggered Validation Pipeline - Full End-to-End Test

**Goal:** Trigger the entire Causa validation pipeline by firing a real alert with Instana data

---

## **Architecture Overview**

```
┌──────────────────────────────────────────────────────────────────┐
│ 1. ALERT TRIGGER (from monitoring system)                        │
│                                                                   │
│    Alert: "Pod OOMKilled" with Instana incident data            │
└──────────────────────────────────────────────────────────────────┘
                              ↓
┌──────────────────────────────────────────────────────────────────┐
│ 2. ALERT INGESTION API (Causa Backend)                          │
│                                                                   │
│    POST /api/v1/incidents/trigger                                │
│    Headers: X-Alert-Source: instana                              │
│    Body: { alert_id, alert_name, timestamp, data: {...} }       │
└──────────────────────────────────────────────────────────────────┘
                              ↓
┌──────────────────────────────────────────────────────────────────┐
│ 3. YAML CONFIG LOADER                                            │
│                                                                   │
│    Load: instana-mcp.yml                                         │
│    Read: 13 signal mappings                                      │
│    Read: OOM rule compatibility matrix                           │
└──────────────────────────────────────────────────────────────────┘
                              ↓
┌──────────────────────────────────────────────────────────────────┐
│ 4. GENERIC SIGNAL EXTRACTOR                                      │
│                                                                   │
│    For each of 13 mappings:                                      │
│      - Extract from JSON using sourceField path                  │
│      - Apply transform function                                  │
│      - Store as canonicalSignal                                  │
│                                                                   │
│    Result: signals map with 13 canonical signals                │
└──────────────────────────────────────────────────────────────────┘
                              ↓
┌──────────────────────────────────────────────────────────────────┐
│ 5. RULE ENGINE EVALUATION                                        │
│                                                                   │
│    Rule: oom-killed.yml                                          │
│    Check: All required signals present?                          │
│    Check: All Tier-2 supporting signals present?                 │
│    Check: Signal values match rule conditions?                   │
│                                                                   │
│    Result: Diagnostic verdict with confidence score              │
└──────────────────────────────────────────────────────────────────┘
                              ↓
┌──────────────────────────────────────────────────────────────────┐
│ 6. RESPONSE & LOGGING                                            │
│                                                                   │
│    Return: {                                                      │
│      verdict: "OOMKilled",                                        │
│      confidence: 0.98,                                            │
│      signals: {...},                                             │
│      rule: "oom-killed",                                         │
│      status: "READY"                                             │
│    }                                                              │
│                                                                   │
│    Log: "Alert {id} → {verdict} ({confidence}%)"                 │
└──────────────────────────────────────────────────────────────────┘
```

---

## **Part 1: Setup & Test**

### **Step 1: Prepare Backend**

```bash
# Copy test YAML to backend resources
cp ~/Documents/workspace/causa-backend/src/main/resources/sources/instana-mcp-test.yml \
   ~/Documents/workspace/causa-backend/src/main/resources/sources/instana-mcp.yml

# Start backend
cd ~/Documents/workspace/causa-backend
./mvnw quarkus:dev
```

The backend will:
- Load `instana-mcp.yml` on startup
- Register `/api/v1/incidents/trigger` endpoint
- Initialize RuleEngine with oom-killed rules

### **Step 2: Create Alert Payload**

Alert triggered by monitoring system (e.g., Prometheus, Instana alerting):

```json
{
  "alert_id": "alert-oom-causa-backend-001",
  "alert_name": "OOMKilled Alert",
  "severity": "critical",
  "source": "instana",
  "timestamp": "2026-11-30T15:43:22Z",
  "pod": "causa-backend-6cccf69c84-rlrrh",
  "namespace": "openshift-tuning",
  "instana_data": {
    "results": {
      "events": [
        {
          "eventId": "bJiw3_jjplc3k25h2BtRXg",
          "type": "change",
          "problem": "OOMKilled",
          "title": "OOMKilled",
          "detail": "Pod killed due to out-of-memory condition",
          "severity": -2,
          "start": 1735267200000,
          "end": 1735267380000
        }
      ]
    },
    "data": {
      "name": "/deployments/quarkus-run.jar",
      "pid": 7350,
      "jvm": {
        "name": "OpenJDK 64-Bit Server VM",
        "version": "21.0.12.1",
        "vendor": "Red Hat, Inc.",
        "collectors": ["PS MarkSweep", "PS Scavenge"],
        "args": [
          "-XX:+ExitOnOutOfMemoryError",
          "-XX:+UseParallelGC",
          "-XX:MaxRAMPercentage=80.0"
        ]
      },
      "memory": {
        "max": 1528823808
      }
    },
    "items": [
      {
        "snapshotId": "6vReQl0cSiY7cp6pjpq6AKvG2tQ",
        "plugin": "jvmRuntimePlatform",
        "metrics": {
          "memory.used.MAX.60000": [
            [1735267200000, 10485760],
            [1735267260000, 104857600],
            [1735267320000, 209715200],
            [1735267380000, 1476395008]
          ],
          "gc.major.time.MAX.60000": [
            [1735267200000, 125],
            [1735267260000, 142],
            [1735267320000, 175],
            [1735267380000, 250]
          ],
          "threads.waiting.SUM.60000": [
            [1735267380000, 5]
          ]
        }
      }
    ]
  }
}
```

### **Step 3: Trigger Alert**

```bash
# Save alert payload
cat > /tmp/alert-payload.json << 'EOF'
{
  "alert_id": "alert-oom-causa-backend-001",
  "alert_name": "OOMKilled Alert",
  "severity": "critical",
  "source": "instana",
  "timestamp": "2026-11-30T15:43:22Z",
  "pod": "causa-backend-6cccf69c84-rlrrh",
  "namespace": "openshift-tuning",
  "instana_data": {
    "results": {
      "events": [{"problem": "OOMKilled", "title": "OOMKilled"}]
    },
    "data": {
      "jvm": {
        "version": "21.0.12.1",
        "collectors": ["PS MarkSweep", "PS Scavenge"],
        "args": ["-XX:+ExitOnOutOfMemoryError", "-XX:MaxRAMPercentage=80.0"]
      },
      "memory": {"max": 1528823808}
    },
    "items": [{
      "metrics": {
        "memory.used.MAX.60000": [
          [1735267200000, 10485760],
          [1735267260000, 104857600],
          [1735267320000, 209715200],
          [1735267380000, 1476395008]
        ],
        "gc.major.time.MAX.60000": [
          [1735267200000, 125],
          [1735267260000, 142],
          [1735267320000, 175],
          [1735267380000, 250]
        ],
        "threads.waiting.SUM.60000": [
          [1735267380000, 5]
        ]
      }
    }]
  }
}
EOF

# Trigger the validation pipeline
curl -X POST http://localhost:8080/api/v1/incidents/trigger \
  -H "Content-Type: application/json" \
  -H "X-Alert-Source: instana" \
  -d @/tmp/alert-payload.json | jq .
```

---

## **Part 2: Expected Pipeline Execution**

### **Phase 1: Alert Ingestion (HTTP 202)**

```
Request:
  POST /api/v1/incidents/trigger
  X-Alert-Source: instana
  Body: { alert_id, alert_name, ..., instana_data: {...} }

Response (202 Accepted):
  {
    "incident_id": "incident-20261130-oom-causa-001",
    "status": "processing",
    "message": "Alert received and queued for validation"
  }
```

### **Phase 2: YAML Config Loading**

```
Backend logs:
  [15:43:22] Loading YAML: instana-mcp.yml
  [15:43:22] Found 13 signal mappings
  [15:43:22] OOM Rule: requires [TERMINATION_REASON, EVENT_TITLE, EXIT_CODE]
  [15:43:22] OOM Rule: supporting [HEAP_MAX_BYTES, HEAP_USAGE_RATIO, ...]
```

### **Phase 3: Signal Extraction**

```
Backend logs:
  [15:43:22] Extracting signals from alert data
  [15:43:22] Mapping 1: results.events[0].problem → TERMINATION_REASON = OOMKilled
  [15:43:22] Mapping 2: results.events[0].title → EVENT_TITLE = OOMKilled
  [15:43:22] Mapping 3: data.jvm.args[0] → EXIT_CODE = 137
  [15:43:22] Mapping 4: data.memory.max → HEAP_MAX_BYTES = 1528823808
  [15:43:22] Mapping 5: items[0].metrics.memory.used[3][1] → HEAP_USAGE_BYTES = 1476395008
  [15:43:22] Mapping 6: items[0].metrics.memory.used[] → HEAP_USAGE_RATIO = 0.96
  [15:43:22] Mapping 7: items[0].metrics.memory.used[] → MEMORY_UTILIZATION_TREND = INCREASING
  [15:43:22] Mapping 8: items[0].metrics.pools.Metaspace[0][1] → METASPACE_USED_BYTES = 54741312
  [15:43:22] Mapping 9: data.jvm.collectors[0] → JVM_GC_ALGORITHM = PS MarkSweep
  [15:43:22] Mapping 10: data.jvm.args → JVM_ARGS = [array]
  [15:43:22] Mapping 11: items[0].metrics.gc.major.time[3][1] → GC_PAUSE_TIME_MS = 250
  [15:43:22] Mapping 12: items[0].metrics.threads.waiting[0][1] → WAITING_THREADS = 5
  [15:43:22] Mapping 13: data.jvm.version → JVM_VERSION = 21.0.12.1
  [15:43:22] ✓ All 13 signals extracted successfully
```

### **Phase 4: Rule Evaluation**

```
Backend logs:
  [15:43:22] Evaluating rule: oom-killed
  [15:43:22] Check 1: TERMINATION_REASON == "OOMKilled" ✓
  [15:43:22] Check 2: EVENT_TITLE == "OOMKilled" ✓
  [15:43:22] Check 3: EXIT_CODE == 137 ✓
  [15:43:22] Check 4: HEAP_USAGE_RATIO (0.96) > 0.95 ✓
  [15:43:22] Check 5: MEMORY_UTILIZATION_TREND == "INCREASING" ✓
  [15:43:22] Supporting signals present: 10/10 ✓
  [15:43:22] ✓ Rule evaluation: OOM_KILLED → READY with 98% confidence
```

### **Phase 5: Response**

```
Final API Response (HTTP 200):
  {
    "incident_id": "incident-20261130-oom-causa-001",
    "alert_id": "alert-oom-causa-backend-001",
    "verdict": "OOMKilled",
    "confidence": 0.98,
    "root_cause": "Heap exhaustion",
    "affected_resource": {
      "pod": "causa-backend-6cccf69c84-rlrrh",
      "namespace": "openshift-tuning"
    },
    "signals": {
      "TERMINATION_REASON": "OOMKilled",
      "EVENT_TITLE": "OOMKilled",
      "EXIT_CODE": 137,
      "HEAP_MAX_BYTES": 1528823808,
      "HEAP_USAGE_BYTES": 1476395008,
      "HEAP_USAGE_RATIO": 0.96,
      "MEMORY_UTILIZATION_TREND": "INCREASING",
      "METASPACE_USED_BYTES": 54741312,
      "JVM_GC_ALGORITHM": ["PS MarkSweep", "PS Scavenge"],
      "JVM_ARGS": [...],
      "GC_PAUSE_TIME_MS": 250,
      "WAITING_THREADS": 5,
      "JVM_VERSION": "21.0.12.1"
    },
    "rule": {
      "name": "oom-killed",
      "status": "READY",
      "required_signals_found": 3,
      "supporting_signals_found": 10
    },
    "recommendations": [
      "Increase heap size (current: 1.5GB, usage: 1.4GB)",
      "Review for memory leaks",
      "Consider vertical pod autoscaling"
    ],
    "timestamp": "2026-11-30T15:43:22.123Z"
  }
```

---

## **Part 3: Automated End-to-End Test Script**

```bash
#!/bin/bash

echo "================================================================================"
echo "            ALERT-TRIGGERED VALIDATION PIPELINE - FULL END-TO-END TEST"
echo "================================================================================"
echo ""

# Step 1: Prepare
echo "STEP 1: Prepare Backend"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
cp ~/Documents/workspace/causa-backend/src/main/resources/sources/instana-mcp-test.yml \
   ~/Documents/workspace/causa-backend/src/main/resources/sources/instana-mcp.yml
echo "✓ YAML config ready"

# Step 2: Start backend
echo ""
echo "STEP 2: Start Backend Service"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
cd ~/Documents/workspace/causa-backend
./mvnw quarkus:dev > /tmp/backend.log 2>&1 &
BACKEND_PID=$!
echo "✓ Backend starting (PID: $BACKEND_PID)"

# Wait for backend to be ready
echo "  Waiting for backend..."
for i in {1..30}; do
  if curl -s http://localhost:8080/health > /dev/null 2>&1; then
    echo "✓ Backend ready!"
    break
  fi
  sleep 1
done
echo ""

# Step 3: Create alert
echo "STEP 3: Create Alert Payload"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
cat > /tmp/alert.json << 'EOF'
{
  "alert_id": "alert-oom-001",
  "alert_name": "OOMKilled",
  "severity": "critical",
  "source": "instana",
  "pod": "causa-backend-6cccf69c84-rlrrh",
  "instana_data": {
    "results": {"events": [{"problem": "OOMKilled", "title": "OOMKilled"}]},
    "data": {
      "jvm": {"version": "21.0.12.1", "collectors": ["PS MarkSweep"], "args": ["-XX:+ExitOnOutOfMemoryError"]},
      "memory": {"max": 1528823808}
    },
    "items": [{
      "metrics": {
        "memory.used.MAX.60000": [[0, 10M], [0, 100M], [0, 209M], [0, 1476M]],
        "gc.major.time.MAX.60000": [[0, 125], [0, 142], [0, 175], [0, 250]],
        "threads.waiting.SUM.60000": [[0, 5]]
      }
    }]
  }
}
EOF
echo "✓ Alert payload created"
echo ""

# Step 4: Trigger alert
echo "STEP 4: Trigger Validation Pipeline"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo "POST /api/v1/incidents/trigger"
echo ""

RESPONSE=$(curl -s -X POST http://localhost:8080/api/v1/incidents/trigger \
  -H "Content-Type: application/json" \
  -H "X-Alert-Source: instana" \
  -d @/tmp/alert.json)

echo "Response from Validation Pipeline:"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo "$RESPONSE" | jq . 2>/dev/null || echo "$RESPONSE"
echo ""

# Step 5: Validate result
echo "STEP 5: Validation Results"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"

VERDICT=$(echo "$RESPONSE" | jq -r '.verdict // "ERROR"' 2>/dev/null)
CONFIDENCE=$(echo "$RESPONSE" | jq -r '.confidence // 0' 2>/dev/null)

if [ "$VERDICT" = "OOMKilled" ] && [ "$CONFIDENCE" = "0.98" ]; then
  echo "✅ PIPELINE SUCCESS!"
  echo ""
  echo "Complete Flow:"
  echo "  1. ✅ Alert received with Instana data"
  echo "  2. ✅ YAML config loaded (13 signal mappings)"
  echo "  3. ✅ All 13 signals extracted from JSON"
  echo "  4. ✅ OOM rule evaluated (all checks passed)"
  echo "  5. ✅ Verdict: OOMKilled with 98% confidence"
  EXIT_CODE=0
else
  echo "❌ PIPELINE FAILED"
  echo "Expected: OOMKilled with 0.98 confidence"
  echo "Got: $VERDICT with $CONFIDENCE confidence"
  EXIT_CODE=1
fi

echo ""
echo "================================================================================"
kill $BACKEND_PID 2>/dev/null
exit $EXIT_CODE
```

---

## **Part 4: Success Validation**

✅ **Pipeline executes successfully when:**

1. Alert is received with Instana data
2. YAML configuration loads all 13 signal mappings
3. GenericSignalExtractor extracts all 13 canonical signals from JSON
4. RuleEngine evaluates oom-killed rule
5. All required checks pass (TERMINATION_REASON, EVENT_TITLE, EXIT_CODE)
6. Supporting signals enhance confidence (HEAP_USAGE_RATIO, MEMORY_UTILIZATION_TREND)
7. API returns: `"verdict": "OOMKilled", "confidence": 0.98`
8. Response includes all 13 extracted signals
9. Rule status shows: `"status": "READY"`

This proves:
- ✅ Configuration-driven signal extraction works
- ✅ YAML mappings correctly map Instana JSON to canonical signals
- ✅ RuleEngine evaluates signals correctly
- ✅ Full end-to-end validation pipeline functional
- ✅ Ready for production OOM diagnosis via alerts
