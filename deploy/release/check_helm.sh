#!/usr/bin/env bash
set -euo pipefail
if helm template test-release deploy/helm/eagle-service --set image.tag=latest >/dev/null 2>&1; then exit 1; fi
for values in deploy/helm/values-gateway.yaml deploy/helm/values-auth.yaml deploy/helm/values-system.yaml; do
  service=$(basename "$values" .yaml | cut -d- -f2)
  proof="image.approvedRef=example.invalid/eagle-$service-service@sha256:$(printf '%064d' 1),image.run=$(printf '%032d' 1)"
  helm lint deploy/helm/eagle-service -f "$values" --set-string "$proof"
  helm template test-release deploy/helm/eagle-service -f "$values" --set-string "$proof" --set serviceMonitor.enabled=true > /dev/null
done
