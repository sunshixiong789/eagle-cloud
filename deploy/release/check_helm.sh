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
  if [[ "$service" != gateway ]]; then
    connection="database.host=pg.internal,database.port=5432,database.name=eagle_$service"
    for plan in "autoscaling.enabled=false,replicaCount=2" "autoscaling.enabled=true,autoscaling.maxReplicas=3,database.allocated=60"; do
      manifest=$(helm template test-release deploy/helm/eagle-service -f "$values" --set-string "$proof" --set "$connection,$plan")
      for key in DB_HOST DB_PORT DB_NAME DB_POOL_MAX; do
        grep -q "name: $key$" <<<"$manifest"
      done
    done
    for change in "autoscaling.enabled=true,autoscaling.maxReplicas=3" rollingExtra=1 database.pool=30                   "extraEnv[0].name=DB_HOST" "extraEnvFrom[0].secretRef.name=unapproved"; do
      if helm template test-release deploy/helm/eagle-service -f "$values" --set-string "$proof" --set "$connection,$change" >/dev/null 2>&1; then
        echo "$service accepted invalid connection policy $change" >&2
        exit 1
      fi
    done
  fi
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
    --set nameOverride=eagle-monolith-service,fullnameOverride=eagle-monolith-service --set "$1"
}
single="monolith.mode=lite,monolith.storageBinding=files,monolith.maxReplicas=1,replicaCount=1,autoscaling.enabled=false,topology.minReplicas=1,topology.minNodes=1,database.allocated=20"
cluster="monolith.mode=ha,monolith.storageBinding=store,monolith.maxReplicas=3,replicaCount=3,autoscaling.enabled=false,topology.minReplicas=3,topology.minNodes=3,database.allocated=60"
lite=$(render_monolith "$single")
if grep -Eq 'topologySpreadConstraints:|HorizontalPodAutoscaler|PodDisruptionBudget' <<<"$lite"; then exit 1; fi
grep -q 'claimName: "files"' <<<"$lite"
grep -q 'mountPath: /data/eagle/storage' <<<"$lite"
grep -q 'type: Recreate' <<<"$lite"
grep -q 'terminationGracePeriodSeconds: 75' <<<"$lite"
grep -q 'startupProbe:' <<<"$lite"
ha=$(render_monolith "$cluster")
grep -q 'minDomains: 3' <<<"$ha"
grep -q 'value: "minio"' <<<"$ha"
grep -q 'key: EAGLE_STORAGE_MINIO_ENDPOINT' <<<"$ha"
elastic="$cluster,autoscaling.enabled=true,autoscaling.minReplicas=3,autoscaling.maxReplicas=4,monolith.maxReplicas=4,database.allocated=80"
scaled=$(render_monolith "$elastic")
grep -q 'maxReplicas: 4' <<<"$scaled"
grep -A1 'name: EAGLE_DEPLOYMENT_REPLICAS' <<<"$scaled" | grep -q 'value: "4"'
for bad in 'replicaCount=1' "$single,replicaCount=2" "$single,monolith.storageBinding=" "$single,autoscaling.enabled=true" \
    "$cluster,database.allocated=0" "$cluster,rollingExtra=1" "$cluster,monolith.storageBinding=" \
    "$cluster,extraEnv[0].name=EAGLE_STORAGE_TYPE,extraEnv[0].value=local" \
    "$cluster,extraEnv[0].name=_JAVA_OPTIONS,extraEnv[0].value=-Xmx1g" \
    "$cluster,extraEnv[0].name=spring_datasource_url,extraEnv[0].value=jdbc:postgresql://other" \
    "$cluster,extraEnvFrom[0].secretRef.name=unapproved" \
    "$elastic,autoscaling.maxReplicas=5" "$elastic,database.allocated=79"; do
  if render_monolith "$bad" >/dev/null 2>&1; then
    echo "invalid monolith values accepted: $bad" >&2
    exit 1
  fi
done
