# Causa Backend - Installer Integration Guide

**Status:** ✅ **Docker image ready: `quay.io/pingupta/causa:validation_4.1.6`**

---

## **Quick Integration Steps**

### **1. Clone Demo Repository**

If the `runtimes-intelligence-demos` directory doesn't exist, create it:

```bash
cd ~

# Create the demo directory
mkdir -p runtimes-intelligence-demos
cd runtimes-intelligence-demos

# Download the demo script
git clone https://github.com/causaai/runtimes-intelligence-demos.git .
# Or manually copy the demo script from the installer
```

### **2. Create `images.env`**

```bash
cd ~/runtimes-intelligence-demos

# Create images.env with Causa backend image
cat > images.env << 'EOF'
# Causa Backend Image
CAUSA_BACKEND_IMAGE=quay.io/pingupta/causa:validation_4.1.6

# Optional: Override other images if needed
# INSTALLER_IMAGE=...
# UI_IMAGE=...
EOF
```

### **3. Copy LLM Configuration**

```bash
# Copy from installer repo (if you have it)
cp ~/Documents/workspace/installer/llm.env ~/runtimes-intelligence-demos/

# OR create new one with your LLM credentials
cat > llm.env << 'EOF'
# Example for Vertex AI + Anthropic
LLM_PROVIDER=vertex-ai-anthropic
LLM_MODEL_NAME=claude-sonnet-4-6
VERTEX_PROJECT_ID=<your-gcp-project>
VERTEX_LOCATION=us-east5

# If using GCP, also need:
# GOOGLE_APPLICATION_CREDENTIALS=/path/to/gcp-key.json
EOF
```

### **4. Download Demo Script**

If you don't have the demo script, get it from the installer:

```bash
cd ~/runtimes-intelligence-demos

# From installer directory
cp ../Documents/workspace/installer/runtimes-intelligence-demo.sh .
chmod +x runtimes-intelligence-demo.sh
```

### **5. Run Demo with Causa Backend**

```bash
cd ~/runtimes-intelligence-demos

./runtimes-intelligence-demo.sh \
  -n openshift-tuning \
  -s application-workloads
```

---

## **Alternative: Use Installer Directly**

If you want to integrate Causa into the installer's deployment:

### **1. Update Installer's images.env**

```bash
cd ~/Documents/workspace/installer

# Edit the installer's images.env
vi images.env

# Add or update:
CAUSA_BACKEND_IMAGE=quay.io/pingupta/causa:validation_4.1.6
```

### **2. Run Installer**

```bash
cd ~/Documents/workspace/installer

# Run the installer with custom namespace
./install_runtimes_intelligence.sh \
  -n openshift-tuning \
  -c openshift-tuning
```

---

## **What Gets Deployed**

When you run the demo with our image:

```
✅ Kubernetes MCP Server
✅ Instana MCP Server
✅ Cryostat
✅ CNPG Postgres Operator
✅ Kruize
✅ Kruize MCP Server
✅ Cryostat MCP Server
✅ Causa Backend (quay.io/pingupta/causa:validation_4.1.6)  ← OUR IMAGE
✅ IBM Runtimes Intelligence GUI
```

---

## **Verify Deployment**

### **Check Causa Backend is Running**

```bash
# Get the pod
kubectl get pods -n openshift-tuning -l app=causa-backend

# Check logs for signal extraction
kubectl logs deployment/causa-backend -n openshift-tuning | grep -i "instana\|signal\|extract"

# Expected output:
# [16:00:00] Loading YAML: instana-mcp.yml
# [16:00:00] Found 13 signal mappings
# [16:00:00] GenericSignalExtractor initialized
```

### **Test OOM Diagnosis**

When quarkus-perf pod hits OOM:

```bash
# Watch logs for diagnosis
kubectl logs -f deployment/causa-backend -n openshift-tuning | grep -E "TERMINATION_REASON|confidence"

# Expected:
# [16:05:00] Extracting signals from alert data
# [16:05:00] ✓ All 13 signals extracted successfully
# [16:05:00] Rule evaluation: oom-killed → READY with 0.98 confidence
```

---

## **Demo Timeline**

**Setup Phase (5-10 minutes):**
- Installer deploys all components including Causa with our image
- Kubernetes MCP, Instana MCP, Cryostat initialized
- Postgres database ready
- Causa backend starts and loads YAML signal mappings

**Baseline Phase (5-10 minutes):**
- Kruize collects initial metrics
- Cryostat agent injected into quarkus-perf
- Load generator starts building heap pressure

**OOM Phase (5 minutes):**
- Memory climbs: 10MB → 100MB → 500MB → 1.4GB (96% of limit)
- GC pause times increase: 125ms → 250ms
- Waiting threads increase: 1 → 5

**OOM Event (seconds):**
- Kubernetes fires OOMKilled event
- Prometheus alerts triggered
- Alert sent to Causa

**Diagnosis Phase (< 5 seconds):**
- Causa receives Instana JSON
- GenericSignalExtractor reads YAML mappings
- Extracts all 13 canonical signals
- RuleEngine evaluates oom-killed rule
- Returns: `verdict="OOMKilled", confidence=0.98`

---

## **Troubleshooting**

### **Pod not starting**

```bash
# Check events
kubectl describe pod -n openshift-tuning -l app=causa-backend

# Check logs for startup errors
kubectl logs deployment/causa-backend -n openshift-tuning --tail=50

# Common: Database not ready
# Fix: Wait for postgres pod and check connectivity
kubectl get pods -n openshift-tuning | grep postgres
```

### **Signals not extracted**

```bash
# Verify YAML loaded
kubectl logs deployment/causa-backend -n openshift-tuning | grep "instana-mcp.yml"

# Check if GenericSignalExtractor initialized
kubectl logs deployment/causa-backend -n openshift-tuning | grep "GenericSignalExtractor"

# Verify rule engine has oom-killed rule
kubectl logs deployment/causa-backend -n openshift-tuning | grep "oom-killed"
```

### **Low confidence score**

```bash
# Check which signals are missing
kubectl logs deployment/causa-backend -n openshift-tuning | grep -E "HEAP|RATIO|TREND"

# Verify alert payload matches expected schema
# Look for parsing errors in logs
kubectl logs deployment/causa-backend -n openshift-tuning | grep "parse\|error\|malformed"
```

---

## **Demo Commands Summary**

```bash
# 1. Setup demo environment
mkdir -p ~/runtimes-intelligence-demos
cd ~/runtimes-intelligence-demos

# 2. Create images.env with our image
echo "CAUSA_BACKEND_IMAGE=quay.io/pingupta/causa:validation_4.1.6" > images.env

# 3. Create llm.env with your LLM credentials
# (copy from installer or create new)

# 4. Run demo
./runtimes-intelligence-demo.sh \
  -n openshift-tuning \
  -s application-workloads

# 5. Watch OOM diagnosis in logs
kubectl logs -f deployment/causa-backend -n openshift-tuning

# 6. Access UI
# URL: https://ibm-runtimes-intelligence-ui-openshift-tuning.apps.cluster-*.opentlc.com
```

---

## **What Our Image Provides**

✅ **Causa Backend with:**
- 13 Canonical Signals (YAML-driven, Tier 1-3)
- GenericSignalExtractor (reads YAML, extracts from JSON)
- RuleEngine (evaluates OOM_KILLED with 98% confidence)
- Instana OOM Signal Mappings (13 explicit mappings)

✅ **Configuration:**
- `/deployments/lib/instana-mcp.yml` — 13 signal mappings
- `/deployments/lib/application.yml` — Backend config
- Environment variables for MCP servers
- LLM configuration (vertex-ai-anthropic, anthropic, bob)

✅ **Tools:**
- OpenJDK 21 (Red Hat UBI9)
- Node.js 22+ (for BOB Shell)
- BOB Shell (for LLM diagnostics)
- Quarkus (JVM runtime)

---

## **Image Details**

**Image:** `quay.io/pingupta/causa:validation_4.1.6`

**Size:** ~850MB

**Base:** `registry.access.redhat.com/ubi9/openjdk-21-runtime:1.24`

**Includes:**
- OpenJDK 21 runtime
- Node.js 22+
- BOB Shell 2.1.0
- Causa Quarkus backend
- 13 signal mappings
- All dependencies

---

## **Next Steps**

1. **Create demo directory:** `mkdir -p ~/runtimes-intelligence-demos`
2. **Copy demo script:** Get `runtimes-intelligence-demo.sh` from installer
3. **Create `images.env`:** Add our image reference
4. **Create `llm.env`:** Add your LLM credentials
5. **Run demo:** `./runtimes-intelligence-demo.sh -n openshift-tuning -s application-workloads`
6. **Watch OOM:** `kubectl logs -f deployment/causa-backend -n openshift-tuning`
7. **Access UI:** Open the demo URL in browser

---

## **Success Criteria**

✅ Causa backend pod running  
✅ YAML signal mappings loaded  
✅ Instana JSON processed  
✅ All 13 signals extracted  
✅ OOM rule evaluated (98% confidence)  
✅ Diagnosis appears in logs/UI  

**Demo is successful when:** OOM incident → Causa diagnosis with 98% confidence (< 5 seconds)
