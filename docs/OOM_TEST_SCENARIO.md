# OOM Scenario Testing on OpenShift

**Goal:** Deploy to OC and test RuleEngine with a real heap OOM scenario

---

## **PART 1: Setup Complete YAML Configuration**

```bash
# Copy the complete YAML to backend resources
cp src/main/resources/sources/instana-mcp-complete.yml \
   src/main/resources/sources/instana-mcp.yml

# Or manually use the 13-signal version
```

---

## **PART 2: Create OOM Test Pod**

Create a test deployment that intentionally triggers OOM:

```bash
# Create OC project
oc new-project causa-rca-test

# Create OOM-triggering pod
cat > /tmp/oom-test-pod.yaml << 'EOF'
apiVersion: v1
kind: Pod
metadata:
  name: oom-test-pod
  namespace: causa-rca-test
spec:
  containers:
  - name: oom-container
    image: openjdk:21-slim
    resources:
      limits:
        memory: "256Mi"  # Small limit to trigger OOM quickly
      requests:
        memory: "256Mi"
    command:
    - java
    - "-XX:+ExitOnOutOfMemoryError"
    - "-XX:MaxRAMPercentage=80.0"
    - "-cp"
    - "/tmp"
    - "OOMTest"  # Custom class that allocates memory
    env:
    - name: OOM_ITERATIONS
      value: "1000"
  restartPolicy: Never
EOF

# Apply pod
oc apply -f /tmp/oom-test-pod.yaml

# Watch for OOMKilled
oc get pod oom-test-pod -w
# Should see: Status "CrashLoopBackOff" with reason "OOMKilled"
```

---

## **PART 3: Trigger OOM with Java Program**

Create a Java program that allocates memory until OOM:

```bash
# Create OOM-triggering Java class
cat > /tmp/OOMTest.java << 'EOF'
import java.util.*;

public class OOMTest {
    public static void main(String[] args) {
        System.out.println("Starting OOM test...");
        System.out.println("Max memory: " + Runtime.getRuntime().maxMemory());
        
        List<byte[]> memoryEater = new ArrayList<>();
        int iteration = 0;
        
        try {
            while (true) {
                // Allocate 10MB per iteration
                byte[] chunk = new byte[10 * 1024 * 1024];
                memoryEater.add(chunk);
                iteration++;
                System.out.println("Iteration " + iteration + ": Allocated " + 
                    (iteration * 10) + "MB");
                Thread.sleep(500);
            }
        } catch (OutOfMemoryError e) {
            System.err.println("OOM at iteration " + iteration);
            System.err.println("Used memory: " + 
                (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()));
            throw e;
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
    }
}
EOF

# Compile and deploy
javac /tmp/OOMTest.java

# Update pod to use the class
# (In practice, you'd create a Docker image with this)
```

---

## **PART 4: Capture Instana Data During OOM**

Before the pod crashes, Instana captures:

```bash
# 1. K8s Events (from manage_events::get_kubernetes_info_events)
#    - problem: "OOMKilled"
#    - detail: "containers with unready status"
#    - timestamp: when OOM occurred

# 2. JVM Snapshot (from manage_infrastructure::get_snapshot)
#    - memory.max: 268435456 (256MB)
#    - jvm.args: ["-XX:+ExitOnOutOfMemoryError", "-XX:MaxRAMPercentage=80.0"]
#    - jvm.collectors: ["PS MarkSweep", "PS Scavenge"]

# 3. JVM Metrics (from manage_infrastructure::get_entities)
#    - memory.used over time: 10MB → 100MB → 200MB → 250MB → OOM
#    - gc.major.time: 125ms, 150ms, 175ms (increasing = thrashing)
#    - threads.waiting: 3+
```

---

## **PART 5: Deploy Backend & Test RuleEngine**

```bash
# 1. Build backend with YAML config
cd causa-backend
./mvnw clean package -DskipTests -Dquarkus.container-image.build=true

# 2. Create Dockerfile
cat > Dockerfile << 'EOF'
FROM openjdk:21-slim
COPY target/quarkus-app /app
WORKDIR /app
ENTRYPOINT ["java", "-jar", "quarkus-run.jar"]
EOF

# 3. Build & push image
docker build -t <registry>/causa-backend:latest .
docker push <registry>/causa-backend:latest

# 4. Deploy to OC
oc set image deployment/causa-backend \
  causa-backend=<registry>/causa-backend:latest

# 5. Wait for deployment
oc rollout status deployment/causa-backend -w
```

---

## **PART 6: Test RuleEngine with OOM Data**

```bash
# Get backend service route
ROUTE=$(oc get route causa-backend -o jsonpath='{.spec.host}')

# Create test incident JSON (from Instana capture)
cat > /tmp/oom-incident.json << 'EOF'
{
  "results": {
    "events": [
      {
        "problem": "OOMKilled",
        "title": "OOMKilled",
        "detail": "containers with unready status: [oom-test-pod]",
        "severity": -2,
        "start": 1735267200000
      }
    ]
  },
  "data": {
    "memory": {
      "max": 268435456
    },
    "jvm": {
      "version": "21.0.12.1",
      "args": ["-XX:+ExitOnOutOfMemoryError", "-XX:MaxRAMPercentage=80.0"],
      "collectors": ["PS MarkSweep", "PS Scavenge"]
    }
  },
  "items": [
    {
      "metrics": {
        "memory.used.MAX.60000": [
          [1735267200000, 10485760],
          [1735267260000, 104857600],
          [1735267320000, 209715200],
          [1735267380000, 262144000]
        ],
        "gc.major.time.MAX.60000": [
          [1735267200000, 125],
          [1735267260000, 150],
          [1735267320000, 175]
        ],
        "threads.waiting.SUM.60000": [
          [1735267380000, 3]
        ]
      }
    }
  ]
}
EOF

# Call RuleEngine diagnosis API
curl -X POST https://${ROUTE}/api/v1/validate \
  -H "Content-Type: application/json" \
  -d @/tmp/oom-incident.json

# EXPECTED OUTPUT:
# {
#   "verdict": "OOMKilled",
#   "confidence": 0.98,
#   "rootCause": "Heap exhaustion",
#   "signals": {
#     "terminationReason": "OOMKilled",
#     "eventTitle": "OOMKilled",
#     "exitCode": 137,
#     "heapMaxBytes": 268435456,
#     "heapUsageRatio": 0.98,
#     "memoryUtilizationTrend": "INCREASING",
#     "jvmGcAlgorithm": ["PS MarkSweep", "PS Scavenge"],
#     "gcPauseTimeMs": 175,
#     "waitingThreads": 3
#   },
#   "rule": "oom-killed",
#   "status": "READY"
# }
```

---

## **PART 7: Verify Results**

✅ **Success Criteria:**

1. **Diagnosis Correct**
   - Verdict: "OOMKilled" (not "OutOfMemory" or "MemoryPressure")
   - Confidence: > 0.95
   - Root Cause: "Heap exhaustion"

2. **All 13 Signals Extracted**
   - Tier 1: terminationReason, eventTitle, exitCode ✓
   - Tier 2: heapMaxBytes, heapUsageBytes, heapUsageRatio, memoryUtilizationTrend, metaspaceUsedBytes ✓
   - Tier 3: jvmGcAlgorithm, jvmArgs, gcPauseTimeMs, waitingThreads, jvmVersion ✓

3. **Rule Validation**
   - Status: "READY"
   - All required signals present
   - Supporting signals enhance confidence

4. **Logs Show Signal Extraction**
   - GenericSignalExtractor logs: "Extracted signal: terminationReason = OOMKilled"
   - RuleEngine logs: "Evaluating OOM rule with 13 signals"
   - Final logs: "Diagnosis: OOMKilled with 98% confidence"

---

## **Troubleshooting**

### **If Signals Missing:**
```bash
# Check YAML is loaded
oc logs deployment/causa-backend | grep "instana-mcp.yml"

# Check GenericSignalExtractor is reading YAML
oc logs deployment/causa-backend | grep "Signal extraction"

# Check signal mappings
oc logs deployment/causa-backend | grep "HEAP_MAX_BYTES"
```

### **If Confidence Low:**
- Verify Tier 2 signals are present (heapUsageRatio, memoryUtilizationTrend)
- Check JVM memory settings in test pod
- Increase heap limit to trigger OOM more gradually

### **If API Returns 500:**
- Check YAML syntax: `oc logs deployment/causa-backend | tail -50`
- Verify JSON input matches expected schema
- Check if GenericSignalExtractor throws exception

---

## **Summary**

This test validates:
✅ YAML configuration loads correctly  
✅ GenericSignalExtractor reads YAML and extracts 13 signals  
✅ RuleEngine evaluates signals against oom-killed rule  
✅ Confidence scoring works (98% for OOM)  
✅ API returns proper diagnostic verdict  
✅ Works end-to-end on OC deployment  
