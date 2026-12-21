#!/usr/bin/env bash
set -euo pipefail
if helm template test-release deploy/helm/eagle-service --set image.tag=latest >/dev/null 2>&1; then exit 1; fi
for values in deploy/helm/values-gateway.yaml deploy/helm/values-auth.yaml deploy/helm/values-system.yaml; do
  service=$(basename "$values" .yaml | cut -d- -f2)
  proof="image.approvedRef=example.invalid/eagle-$service-service@sha256:$(printf '%064d' 1),image.run=$(printf '%032d' 1)"
  helm lint deploy/helm/eagle-service -f "$values" --set-string "$proof"
  manifest=$(helm template test-release deploy/helm/eagle-service -f "$values" --set-string "$proof" --set serviceMonitor.enabled=true)
  grep -q 'topologyKey: kubernetes.io/hostname' <<<"$manifest"
  grep -q 'minDomains: 2' <<<"$manifest"
  grep -q 'whenUnsatisfiable: DoNotSchedule' <<<"$manifest"
  for low in autoscaling.minReplicas=1 autoscaling.enabled=false,replicaCount=1 topology.minReplicas=3 topology.minNodes=1; do
    if helm template test-release deploy/helm/eagle-service -f "$values" --set-string "$proof" --set "$low" >/dev/null 2>&1; then
      echo "$service failed to reject $low" >&2
      exit 1
    fi
  done
done

# 单体使用同一镜像，Lite 不要求多节点，HA 和更高的签收下限必须落入调度条件。
mono="image.approvedRef=example.invalid/eagle-monolith-service@sha256:$(printf '%064d' 1),image.run=$(printf '%032d' 1)"
render_monolith() {
  helm template test-release deploy/helm/eagle-service --set-string "$mono" \
    --set nameOverride=eagle-monolith-service,autoscaling.enabled=false --set "$1"
}
lite=$(render_monolith 'replicaCount=1,topology.minReplicas=1,topology.minNodes=1')
if grep -q 'topologySpreadConstraints:' <<<"$lite"; then exit 1; fi
if render_monolith 'replicaCount=1' >/dev/null 2>&1; then exit 1; fi
ha=$(render_monolith 'replicaCount=3,topology.minReplicas=3,topology.minNodes=3')
grep -q 'minDomains: 3' <<<"$ha"
