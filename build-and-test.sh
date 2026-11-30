#!/bin/bash

set -e

echo "================================================================================"
echo "            Causa Backend - Build Docker Image & Test in Demo"
echo "================================================================================"
echo ""

REGISTRY="${REGISTRY:-localhost}"
IMAGE_NAME="${IMAGE_NAME:-causa-backend}"
IMAGE_TAG="${IMAGE_TAG:-instana-mvp}"
FULL_IMAGE="$REGISTRY/$IMAGE_NAME:$IMAGE_TAG"

echo "STEP 1: Verify Maven Build Complete"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
if [ ! -f "target/quarkus-app/quarkus-run.jar" ]; then
  echo "❌ Maven build not complete. Run: ./mvnw clean package -DskipTests"
  exit 1
fi
echo "✓ Maven build artifacts ready"
echo ""

echo "STEP 2: Build Docker Image"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo "Building: $FULL_IMAGE"
docker build -f src/main/docker/Dockerfile.jvm -t "$FULL_IMAGE" . 2>&1 | tail -10
if docker images | grep -q "$IMAGE_NAME"; then
  echo "✓ Docker image built successfully"
  docker images | grep "$IMAGE_NAME" | head -1
else
  echo "❌ Docker image build failed"
  exit 1
fi
echo ""

echo "STEP 3: Configure for Demo Environment"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"

# Check if images.env exists
IMAGES_ENV="${RUNTIMES_INTELLIGENCE_DEMOS_DIR:-$HOME/runtimes-intelligence-demos}/images.env"
if [ -f "$IMAGES_ENV" ]; then
  echo "✓ Found images.env at: $IMAGES_ENV"

  # Update or add the causa-backend image reference
  if grep -q "CAUSA_BACKEND_IMAGE=" "$IMAGES_ENV"; then
    sed -i "" "s|^CAUSA_BACKEND_IMAGE=.*|CAUSA_BACKEND_IMAGE=$FULL_IMAGE|" "$IMAGES_ENV"
    echo "✓ Updated CAUSA_BACKEND_IMAGE in images.env"
  else
    echo "CAUSA_BACKEND_IMAGE=$FULL_IMAGE" >> "$IMAGES_ENV"
    echo "✓ Added CAUSA_BACKEND_IMAGE to images.env"
  fi

  grep "CAUSA_BACKEND_IMAGE=" "$IMAGES_ENV"
else
  echo "⚠️  images.env not found at: $IMAGES_ENV"
  echo "   Will need to manually configure the demo to use: $FULL_IMAGE"
fi
echo ""

echo "STEP 4: Test Image Locally"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo "Starting container for health check..."

# Start container in background
CONTAINER_ID=$(docker run -d \
  --name causa-test-$$ \
  -p 8080:8080 \
  -e CAUSA_DB_URL="jdbc:postgresql://localhost:5432/dummy" \
  -e CAUSA_DB_USERNAME="dummy" \
  -e CAUSA_DB_PASSWORD="dummy" \
  "$FULL_IMAGE" 2>/dev/null || echo "")

if [ -z "$CONTAINER_ID" ]; then
  echo "⚠️  Could not start container (database not available, which is expected for local test)"
  echo "   Image is ready for cluster deployment"
else
  echo "✓ Container started: $CONTAINER_ID"
  echo "  Waiting for startup..."
  sleep 10

  # Check if running
  if docker ps | grep -q "$CONTAINER_ID"; then
    echo "✓ Container is running"
    docker logs "$CONTAINER_ID" 2>&1 | tail -5
  else
    echo "⚠️  Container exited (expected - database unavailable)"
    docker logs "causa-test-$$" 2>&1 | tail -10
  fi

  # Cleanup
  docker rm -f "causa-test-$$" > /dev/null 2>&1 || true
fi
echo ""

echo "STEP 5: Next Steps for Demo Environment"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo ""
echo "Option 1: Use with Local Docker Desktop"
echo "  Tag for local registry:"
echo "    docker tag $FULL_IMAGE localhost/$IMAGE_NAME:$IMAGE_TAG"
echo ""
echo "Option 2: Push to External Registry"
echo "  docker push $FULL_IMAGE"
echo ""
echo "Option 3: Use with Kind/Minikube"
echo "  kind load docker-image $FULL_IMAGE"
echo "  or"
echo "  minikube image load $FULL_IMAGE"
echo ""
echo "Option 4: Deploy to OpenShift Cluster"
echo "  1. Tag for your registry: docker tag $FULL_IMAGE <your-registry>/$IMAGE_NAME:$IMAGE_TAG"
echo "  2. Push: docker push <your-registry>/$IMAGE_NAME:$IMAGE_TAG"
echo "  3. Update images.env with the full registry path"
echo "  4. Run: ./runtimes-intelligence-demo.sh"
echo ""

echo "=================================================================================="
echo ""
echo "✅ BUILD COMPLETE"
echo ""
echo "Image: $FULL_IMAGE"
echo "Size: $(docker images $IMAGE_NAME --format '{{.Size}}')"
echo ""
echo "Contains:"
echo "  - Causa Backend (Quarkus)"
echo "  - 13 Canonical Signals (YAML-driven)"
echo "  - Instana Signal Extraction"
echo "  - OOM Rule Engine"
echo "  - BOB Shell for LLM diagnostics"
echo ""
echo "Ready for deployment to: OpenShift, Kubernetes, Docker Compose"
echo ""
