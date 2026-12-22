#!/usr/bin/env bash
set -euo pipefail

: "${GCP_PROJECT_ID:?}" "${AR_REPOSITORY:?}" "${CLOUD_RUN_SERVICE:?}" "${CLOUD_RUN_NEW_SERVICE:?}"
: "${IMAGE_DIGEST:?}" "${RUN_SERVICE_ACCOUNT:?}" "${RUNTIME_ENV_FILE:?}" "${RUNTIME_SECRET_REFS:?}"
region=asia-northeast3
[[ $GCP_PROJECT_ID =~ ^[a-z][a-z0-9-]{4,28}[a-z0-9]$ ]]
[[ $AR_REPOSITORY =~ ^[a-z][a-z0-9-]{0,61}[a-z0-9]$ ]]
if [[ $CLOUD_RUN_SERVICE == "$CLOUD_RUN_NEW_SERVICE" ]]; then
  echo '기존 서비스와 다른 이름을 지정해 주세요.' >&2
  exit 1
fi
[[ $CLOUD_RUN_NEW_SERVICE =~ ^[a-z][a-z0-9-]{0,47}[a-z0-9]$ ]]
[[ $IMAGE_DIGEST =~ ^sha256:[a-f0-9]{64}$ ]]
[[ -r $RUNTIME_ENV_FILE ]]

vpc_args=()
if [[ -n ${RUN_VPC_NETWORK:-}${RUN_VPC_SUBNET:-} ]]; then
  : "${RUN_VPC_NETWORK:?}" "${RUN_VPC_SUBNET:?}"
  vpc_args=(--network="$RUN_VPC_NETWORK" --subnet="$RUN_VPC_SUBNET" --vpc-egress=private-ranges-only)
fi

# 여덟 변수는 Secret Manager의 숫자 버전으로만 연결해요.
keys=(DB_URL DB_USERNAME DB_PASSWORD JWT_SECRET GEMINI_API_KEY GOOGLE_MAPS_API_KEY MAIL_USERNAME MAIL_PASSWORD)
ref_pattern='([A-Z_]+)=([a-zA-Z0-9_-]+|projects/[0-9]+/secrets/[a-zA-Z0-9_-]+):[1-9][0-9]*'
secret_refs_pattern="^$ref_pattern(,$ref_pattern){7}$"
if ! [[ $RUNTIME_SECRET_REFS =~ $secret_refs_pattern ]]; then
  echo 'Secret 참조 여덟 개에 숫자 버전을 지정해 주세요.' >&2
  exit 1
fi
for key in "${keys[@]}"; do
  if [[ ,$RUNTIME_SECRET_REFS, != *,"$key="* ]]; then
    echo "Secret 참조에 $key 변수가 필요해요." >&2
    exit 1
  fi
done

existing=$(gcloud run services list --project="$GCP_PROJECT_ID" --region="$region" \
  --filter="metadata.name=$CLOUD_RUN_NEW_SERVICE" --format='value(metadata.name)')
if [[ -n $existing ]]; then
  echo '새 서비스 이름이 이미 사용 중이에요.' >&2
  exit 1
fi

image="$region-docker.pkg.dev/$GCP_PROJECT_ID/$AR_REPOSITORY/backend@$IMAGE_DIGEST"
gcloud run deploy "$CLOUD_RUN_NEW_SERVICE" --project="$GCP_PROJECT_ID" --region="$region" \
  --service-account="$RUN_SERVICE_ACCOUNT" --no-allow-unauthenticated \
  --min=1 --max=3 --no-cpu-throttling \
  ${vpc_args[@]+"${vpc_args[@]}"} \
  --container=app --image="$image" --port=8080 --cpu=1 --memory=1Gi \
  --startup-probe='httpGet.path=/actuator/health,httpGet.port=8080,periodSeconds=5,timeoutSeconds=2,failureThreshold=24' \
  --env-vars-file="$RUNTIME_ENV_FILE" --set-secrets="$RUNTIME_SECRET_REFS"
