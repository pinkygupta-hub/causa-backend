# Causa Backend - IBM Runtimes Intelligence Demo Setup

**Goal:** Deploy and test the Instana OOM signal extraction POC in the full demo environment with Kubernetes, Kruize, Cryostat, and real-time monitoring.

---

## **Quick Start**

### **1. Build Docker Image**

```bash
cd ~/Documents/workspace/causa-backend

# Build the image
./mvnw clean package -DskipTests
docker build -f src/main/docker/Dockerfile.jvm -t causa-backend:instana-mvp .

# Or use the provided build script
./build-and-test.sh
```

**Image includes:**
- Causa RCA backend (Quarkus JVM)
- 13 canonical signals (YAML-driven Instana mappings)
- GenericSignalExtractor (reads YAML, extracts from JSON)
- RuleEngine (evaluates OOM_KILLED rule)
- BOB Shell (LLM diagnostics)

### **2. Push to Docker Registry**

```bash
# Option A: Local Docker Desktop
docker tag causa-backend:instana-mvp localhost/causa-backend:instana-mvp

# Option B: Docker Hub (requires login)
docker tag causa-backend:instana-mvp <your-docker-user>/causa-backend:instana-mvp
docker push <your-docker-user>/causa-backend:instana-mvp

# Option C: Private registry (e.g., Quay, artifactory)
docker tag causa-backend:instana-mvp <registry>/causa-backend:instana-mvp
docker push <registry>/causa-backend:instana-mvp
```

### **3. Load into Kubernetes Cluster**

**For Kind:**
```bash
kind load docker-image causa-backend:instana-mvp
```

**For Minikube:**
```bash
minikube image load causa-backend:instana-mvp
```

**For OpenShift (via registry):**
```bash
# Push to your cluster's internal registry
docker push <cluster-registry>/causa-backend:instana-mvp
```

### **4. Configure Demo Environment**

Locate your demo directory (created by `runtimes-intelligence-demo.sh`):

```bash
cd ~/runtimes-intelligence-demos

# Edit images.env
vi images.env

# Add or update:
CAUSA_BACKEND_IMAGE=causa-backend:instana-mvp
# Or if using external registry:
CAUSA_BACKEND_IMAGE=<your-registry>/causa-backend:instana-mvp
```

### **5. Run the Demo**

```bash
# From the runtimes-intelligence-demos directory
./runtimes-intelligence-demo.sh \
  -n openshift-tuning \
  -s application-workloads
```

**What this does:**
1. ✅ Deploys Causa backend with your image
2. ✅ Deploys quarkus-perf workload with chaos enabled
3. ✅ Installs Kruize for resource recommendations
4. ✅ Installs Cryostat for JFR profiling
5. ✅ Configures Instana monitoring
6. ✅ Triggers OOM heap pressure scenario
7. ✅ Causes alerts to fire → Causa RCA → Diagnosis

---

## **Testing Signal Extraction in Demo**

### **Verify Instana Data is Collected**

```bash
# Get Instana pod
kubectl get pods -n openshift-tuning -l app=causa-backend

# Check logs for signal extraction
kubectl logs -f deployment/causa-backend -n openshift-tuning | grep -i "signal\|extract\|instana"
```

### **Trigger OOM Manually (Optional)**

```bash
# Get quarkus-perf pod
POD=$(kubectl get pods -n application-workloads -l app=quarkus-perf -o jsonpath='{.items[0].metadata.name}')

# Exec into pod and trigger heap pressure
kubectl exec -it $POD -n application-workloads -- \
  curl -X POST http://localhost:8080/chaos/memory/enable \
    -H "X-Chaos-Memory-Growth-Rate: 100" \
    -H "X-Chaos-Memory-Max-MB: 1024"

# Monitor memory growth
kubectl top pod $POD -n application-workloads --containers
```

### **Inspect OOM Signals in Logs**

```bash
# Watch Causa backend for signal extraction
kubectl logs -f deployment/causa-backend -n openshift-tuning \
  --tail=100 | grep -E "TERMINATION_REASON|HEAP_USAGE_RATIO|MEMORY_UTILIZATION_TREND"

# Expected output when OOM occurs:
# [15:43:22] Extracting signals from alert data
# [15:43:22] Mapping 1: results.events[0].problem → TERMINATION_REASON = OOMKilled
# [15:43:22] Mapping 2: results.events[0].title → EVENT_TITLE = OOMKilled
# [15:43:22] Mapping 3: data.jvm.args[0] → EXIT_CODE = 137
# ...
# [15:43:22] ✓ All 13 signals extracted successfully
# [15:43:22] Evaluating rule: oom-killed
# [15:43:22] ✓ Rule evaluation: OOM_KILLED → READY with 98% confidence
```

### **Query OOM Diagnosis via API**

```bash
# Get the Causa backend route
ROUTE=$(kubectl get route -n openshift-tuning -l app=causa-backend -o jsonpath='{.items[0].spec.host}')

# Send OOM incident JSON
curl -X POST https://$ROUTE/api/v1/validate \
  -H "Content-Type: application/json" \
  -d @oom-incident-test.json | jq .

# Expected response:
# {
#   "verdict": "OOMKilled",
#   "confidence": 0.98,
#   "signals": {
#     "TERMINATION_REASON": "OOMKilled",
#     "EVENT_TITLE": "OOMKilled",
#     "EXIT_CODE": 137,
#     "HEAP_USAGE_RATIO": 0.96,
#     "MEMORY_UTILIZATION_TREND": "INCREASING",
#     ...
#   },
#   "rule": "oom-killed",
#   "status": "READY"
# }
```

---

## **Demo Scenario - What to Expect**

### **Phase 1: Setup (5-10 minutes)**
- ✅ Causa backend deployed
- ✅ Database initialized
- ✅ YAML signal mappings loaded
- ✅ quarkus-perf workload started

### **Phase 2: Baseline (5-10 minutes)**
- Kruize collects initial metrics
- Cryostat agent injected into quarkus-perf
- Load generator starts building heap pressure

### **Phase 3: OOM Pressure (5 minutes)**
- Memory usage climbs: 10MB → 100MB → 500MB → 1.4GB (96% of limit)
- GC pause times increase: 125ms → 250ms (thrashing)
- Waiting threads increase: 1 → 5 (contention)

### **Phase 4: OOM Event (seconds)**
- Kubernetes OOMKilled event fired
- Prometheus alerts triggered
- Alertmanager sends webhook to Causa

### **Phase 5: Diagnosis (seconds)**
- Causa receives OOM incident JSON from Instana
- GenericSignalExtractor reads YAML mappings
- Extracts all 13 canonical signals from Instana data
- RuleEngine evaluates oom-killed rule
- Returns: `verdict="OOMKilled", confidence=0.98`

### **Phase 6: Results (visible in UI)**
- Diagnosis appears in Causa dashboard
- Recommendations generated:
  - "Increase heap size (current: 1.5GB, usage: 1.4GB)"
  - "Review for memory leaks"
- Kruize provides resource optimization suggestions
- Cryostat JFR profile analyzed for GC patterns

---

## **Environment Variables for Causa Backend**

Configure these when deploying:

```bash
# Database
CAUSA_DB_URL=jdbc:postgresql://iri-db-rw:5432/iri-db
CAUSA_DB_USERNAME=causa_backend
CAUSA_DB_PASSWORD=<secure-password>

# MCP Configuration
CAUSA_MCP_CONFIG_FILE=sources/instana-mcp.yml
CAUSA_MCP_K8S_ENDPOINT=http://kubernetes-mcp-server:8080
CAUSA_MCP_KRUIZE_ENDPOINT=http://kruize-mcp-server-service:8080
CAUSA_MCP_CRYOSTAT_ENDPOINT=http://cryostat-mcp:8000
CAUSA_MCP_FILESYSTEM_ENDPOINT=http://filesystem-mcp-server:8080

# LLM (from llm.env)
LLM_PROVIDER=vertex-ai-anthropic
LLM_MODEL_NAME=claude-sonnet-4-6
VERTEX_PROJECT_ID=<your-gcp-project>
VERTEX_LOCATION=us-east5
GOOGLE_APPLICATION_CREDENTIALS=/etc/secret/gcp-key.json

# Cluster
CAUSA_CLUSTER_NAME=runtimes-intelligence
CAUSA_CLUSTER_TARGET_TYPE=cluster
```

---

## **Troubleshooting**

### **Pod not starting - Database connection failed**

```bash
# Check database connectivity
kubectl port-forward svc/iri-db-rw 5432:5432 -n openshift-tuning

# From another terminal:
psql -h localhost -U causa_backend -d iri-db

# If password needed:
kubectl get secret -n openshift-tuning -o jsonpath='{.data.password}' | base64 -d
```

### **Signals not extracted**

```bash
# Verify YAML config is loaded
kubectl logs deployment/causa-backend -n openshift-tuning | grep "instana-mcp.yml"

# Check if GenericSignalExtractor is initialized
kubectl logs deployment/causa-backend -n openshift-tuning | grep -i "signal.*extractor"

# Inspect the YAML for syntax errors
kubectl exec -it deployment/causa-backend -n openshift-tuning -- \
  cat /deployments/lib/instana-mcp.yml | head -30
```

### **OOM Rule not evaluating**

```bash
# Check if oom-killed rule is loaded
kubectl logs deployment/causa-backend -n openshift-tuning | grep -i "oom.*rule"

# Verify all Tier 1 signals present in alert
kubectl logs deployment/causa-backend -n openshift-tuning | grep "TERMINATION_REASON\|EVENT_TITLE\|EXIT_CODE"
```

### **Confidence score wrong**

```bash
# Check signal confidence values in YAML
grep -A 2 "confidence:" src/main/resources/sources/instana-mcp.yml

# Calculate: 98% = 0.98 × Tier1_signals × Tier2_supporting / max_signals
# Base: 0.98 (requires TERMINATION_REASON + EVENT_TITLE + EXIT_CODE)
# Boosted by: HEAP_USAGE_RATIO (0.95), MEMORY_UTILIZATION_TREND (0.90), etc.
```

---

## **Demo Presentation Script**

```
"This is the Causa RCA backend with our new no-code Instana integration.

Watch what happens when the quarkus-perf pod hits memory limits:

1. The pod memory usage climbs to 96% of its limit (1.4GB / 1.5GB)
2. Garbage collection starts thrashing: pauses go from 125ms to 250ms
3. Kubernetes detects the OOMKilled condition
4. Prometheus fires a critical alert
5. Alertmanager sends the alert to Causa as an Instana JSON payload

Now, Causa doesn't use hardcoded Java code for signal extraction.
Instead, it uses YAML mappings that describe how to find signals in Instana data:

  sourceField: 'results.events[0].problem' → canonicalSignal: TERMINATION_REASON
  sourceField: 'data.memory.max' → canonicalSignal: HEAP_MAX_BYTES
  sourceField: 'items[0].metrics.memory.used[...]' → canonicalSignal: HEAP_USAGE_RATIO

The GenericSignalExtractor reads these YAML mappings and automatically extracts
all 13 canonical signals from the Instana JSON — no code changes needed!

Then the RuleEngine evaluates these signals against the oom-killed rule:
  ✓ TERMINATION_REASON = OOMKilled
  ✓ EVENT_TITLE = OOMKilled
  ✓ EXIT_CODE = 137
  ✓ HEAP_USAGE_RATIO = 0.96 (> 0.95)
  ✓ MEMORY_UTILIZATION_TREND = INCREASING

The rule fires with 98% confidence and returns:
  verdict: OOMKilled
  confidence: 0.98
  status: READY

All from configuration, not code. Want to add Datadog? Just add new YAML mappings.
Want to change the OOM rule logic? Update the YAML rule definition. No Java compilation."
```

---

## **Post-Demo Steps**

1. **Analyze Results**
   - Review signal extraction logs
   - Check confidence scoring math
   - Examine Kruize recommendations

2. **Gather Feedback**
   - Is YAML easier to understand than Java?
   - Should we add more signals?
   - What other rules would be valuable?

3. **Prepare for Production**
   - Harden signal extraction error handling
   - Add multi-rule evaluation
   - Integrate with alerting team for custom signals

---

## **Files Reference**

**Configuration:**
- `src/main/resources/sources/instana-mcp.yml` — 13 signal mappings
- `src/main/resources/application.yml` — Backend config (includes MCP settings)

**Documentation:**
- `docs/ALERT_TRIGGER_VALIDATION.md` — Complete pipeline architecture
- `docs/POC_COMPLETION_SUMMARY.md` — Executive summary
- `docs/INSTANA_SIGNALS_MAPPING.md` — Signal reference (408 lines)
- `docs/OOM_TEST_SCENARIO.md` — Step-by-step testing guide

**Test Scripts:**
- `validate-instana-oom.sh` — End-to-end validation
- `build-and-test.sh` — Docker build automation

---

## **Success Criteria**

✅ Causa backend deployed successfully  
✅ YAML signal mappings loaded on startup  
✅ OOM alert received and processed  
✅ All 13 signals extracted from Instana JSON  
✅ OOM rule evaluated with 98% confidence  
✅ Diagnosis appears in UI with recommendations  
✅ No Java code compilation needed  
✅ Configuration-driven signal extraction works  

**Demo is successful when:** Instana OOM JSON → Cause diagnosis with 98% confidence (< 5 seconds)
