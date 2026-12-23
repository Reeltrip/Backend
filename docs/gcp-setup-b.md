# B안 GCP 만들기 (VM 한 대 + MySQL 컨테이너)

[deployment-vm.md](deployment-vm.md)의 VM을 띄우기 전에 GCP에 만들 것을 실행할 순서대로 적었어요. 이 문서의 명령은 아직 아무도 실행하지 않았어요. 주인이 한 단계씩 확인하고 실행해요.

- 승인 표시: **[무료]** 돈이 들지 않아요. **[비용 발생]** 만들면 돈이 나가요. **[운영 영향]** 밖에서 보이거나, 권한이 열리거나, 서비스가 바뀌어요.
- 리전은 서울(`asia-northeast3`), 영역은 `asia-northeast3-a`예요.
- 비용은 2026-12-22에 공식 가격표에서 확인한 값이에요. 월 금액은 시간당 단가 × 730시간이에요. 가격표에서 서울 값을 따로 못 본 항목은 "확인 필요"로 적었어요.

## 0. 주인이 콘솔에서 할 일

gcloud로 못 하거나, 결제·외부 서비스라 주인이 직접 해야 하는 일이에요.

### 0-1. 프로젝트, 결제 계정, $300 크레딧 **[비용 발생]**

1. https://console.cloud.google.com/projectcreate 에서 새 프로젝트를 만들어요. 프로젝트 ID를 아래 `PROJECT_ID`에 넣어요.
2. 결제 → "결제 계정 연결"로 결제 계정을 붙여요. 결제 계정 ID(`000000-000000-000000`)를 `BILLING_ACCOUNT_ID`에 넣어요.
3. $300 크레딧 대상인지 확인해요. 공식 조건은 [free-cloud-features](https://docs.cloud.google.com/free/docs/free-cloud-features)에 있어요.
   - Google Cloud·Google Maps Platform·Firebase에서 결제한 적이 없어야 해요.
   - 무료 체험을 받은 적이 없어야 해요.
   - 크레딧은 90일 동안 써요.
   - 2026-11-16 이후 가입하면 크레딧으로 Gemini platform 요금을 낼 수 없어요. Gemini 키는 AI Studio에서 따로 받아요.
   - 결제 → 크레딧 화면에 "무료 체험판 크레딧"이 보이면 대상이에요.

### 0-2. Maps Map ID **[무료]**

gcloud 명령이 없어요. [공식 안내](https://developers.google.com/maps/documentation/javascript/map-ids/get-map-id)대로 콘솔에서 만들어요.

1. https://console.cloud.google.com/google/maps-apis/studio/maps (Google Maps Platform → 지도 관리)로 가요.
2. "지도 ID 만들기"를 눌러요. 이름은 `wayvi-web`, 유형은 JavaScript · 벡터예요.
3. 저장한 뒤 지도 ID를 0-3의 `VITE_GOOGLE_MAPS_MAP_ID`에 써요. 프로젝트 편집자 이상 권한이 필요해요.

### 0-3. Vercel 환경 변수 **[운영 영향]**

FE 저장소(`Reeltrip/Frontdoor`)는 세 값을 읽어요. 바꾸는 시점은 첫 배포의 health 확인(18단계) 뒤예요(20단계).

| 이름 | 값 | 출처 |
| --- | --- | --- |
| `VITE_API_BASE_URL` | `https://STATIC_IP` (끝에 `/` 없이) | 6단계 고정 IP |
| `VITE_GOOGLE_MAPS_API_KEY` | 프론트 Maps 키 | 11-3단계 |
| `VITE_GOOGLE_MAPS_MAP_ID` | 0-2의 지도 ID | |

- 설정 위치는 Vercel 대시보드 → Frontdoor 프로젝트 → Settings → Environment Variables예요. Production과 Preview에 모두 넣어요.
- 넣은 뒤 다시 배포해야 값이 반영돼요(`VITE_` 값은 빌드할 때 들어가요).
- 지금 FE 기본값은 Cloud Run 주소(`src/shared/lib/env.ts`)예요. `VITE_API_BASE_URL`을 바꾸는 순간 FE가 새 VM의 **빈 DB**를 봐요. Cloud Run DB의 회원·카드는 옮기지 않아요.
- 되돌리기: 세 값을 지우거나 이전 값으로 바꾸고 다시 배포해요.

## 1. 공통 변수 **[무료]**

아래 단계의 명령은 이 변수를 쓴 셸에서 실행해요.

```sh
PROJECT_ID=REPLACE_PROJECT_ID
BILLING_ACCOUNT_ID=REPLACE_BILLING_ACCOUNT_ID
OWNER_EMAIL=REPLACE_OWNER_EMAIL
REGION=asia-northeast3
ZONE=asia-northeast3-a
PHOTO_BUCKET=REPLACE_PHOTO_BUCKET      # 전역에서 고유해야 해요. 예: wayvi-photos-<숫자>
BACKUP_BUCKET=REPLACE_BACKUP_BUCKET    # 예: wayvi-backup-<숫자>
VM_SA=wayvi-vm@$PROJECT_ID.iam.gserviceaccount.com
DEPLOY_SA=wayvi-deploy@$PROJECT_ID.iam.gserviceaccount.com
gcloud config set project "$PROJECT_ID"
PROJECT_NUMBER=$(gcloud projects describe "$PROJECT_ID" --format='value(projectNumber)')
```

- 왜: 이름을 한곳에 모아 오타를 막아요.
- 비용: 없어요.
- 되돌리기: 없어요. `gcloud config unset project`만 하면 돼요.

## 2. API 켜기 **[무료]**

```sh
gcloud services enable \
  compute.googleapis.com secretmanager.googleapis.com artifactregistry.googleapis.com \
  iamcredentials.googleapis.com sts.googleapis.com iam.googleapis.com cloudresourcemanager.googleapis.com \
  apikeys.googleapis.com monitoring.googleapis.com logging.googleapis.com iap.googleapis.com \
  oslogin.googleapis.com billingbudgets.googleapis.com cloudquotas.googleapis.com \
  storage.googleapis.com youtube.googleapis.com \
  places.googleapis.com routes.googleapis.com maps-backend.googleapis.com
```

| API | 쓰는 곳 |
| --- | --- |
| compute, oslogin, iap | VM, GitHub Actions의 `gcloud compute ssh --tunnel-through-iap` |
| secretmanager | `fetch-secrets.sh` |
| artifactregistry | 앱 이미지 |
| iamcredentials, sts, iam | GitHub Actions WIF, 서비스 계정 |
| cloudresourcemanager | 프로젝트 IAM 명령 |
| apikeys | 11단계 API 키 |
| monitoring, logging | Ops Agent, 업타임 체크, 알림 |
| billingbudgets | 3단계 예산 |
| cloudquotas | 4단계 할당량 조회 |
| storage | 사진 업로드(`GoogleCloudStorageClient`), 백업 |
| youtube | `YOUTUBE_API_KEY`(PR #106의 `www.googleapis.com/youtube/v3/videos`) |
| places | 백엔드 `places:searchText`·사진, FE 장소 사진 |
| routes | `directions/v2:computeRoutes` |
| maps-backend | FE Maps JavaScript |

- 코드가 부르는 API 가운데 `generativelanguage.googleapis.com`(Gemini)도 있어요. 하지만 키를 AI Studio에서 따로 받으면 이 프로젝트에서 켤 필요가 없어요. 이 프로젝트의 키를 쓸 때만 켜요.
- YouTube oEmbed(`youtube.com/oembed`)는 키가 필요 없는 공개 주소예요.
- 비용: API를 켜는 것만으로는 돈이 들지 않아요. Maps 요금은 쓴 만큼 나가고, 4단계 할당량이 상한이에요.
- 되돌리기: `gcloud services disable 서비스이름 --force`

## 3. 예산 알림 **[무료]**

인프라 몫 $25에, 4단계에서 고른 Maps 하루 상한의 월 최대 과금을 더해요(맨 끝 "월 비용" 표).

| Maps 하루 상한 | 예산 금액 |
| --- | --- |
| 33건 | $26 |
| 80건 | $88 |
| 300건 | $417 |

```sh
BUDGET_AMOUNT=88USD   # 상한에 맞춰 바꿔요
gcloud billing budgets create --billing-account="$BILLING_ACCOUNT_ID" \
  --display-name="wayvi-monthly" --budget-amount="$BUDGET_AMOUNT" \
  --filter-projects="projects/$PROJECT_ID" \
  --credit-types-treatment=exclude-all-credits \
  --threshold-rule=percent=0.5 --threshold-rule=percent=0.9 --threshold-rule=percent=1.0
```

- 왜: 돈이 쓰이기 시작하면 바로 알 수 있게 가장 먼저 걸어요. 알림은 결제 계정 관리자 메일로 가요.
- `--credit-types-treatment=exclude-all-credits`를 붙이는 이유가 있어요. 기본값은 크레딧을 뺀 금액으로 계산해서, $300 크레딧이 남아 있는 동안 알림이 울리지 않아요.
- 예산은 알림만 보내고 과금을 멈추지 않아요. 멈추는 건 4단계 할당량이에요.
- 비용: 없어요.
- 되돌리기:

```sh
gcloud billing budgets list --billing-account="$BILLING_ACCOUNT_ID" --format='value(name,displayName)'
gcloud billing budgets delete 예산이름 --billing-account="$BILLING_ACCOUNT_ID"
```

## 4. Maps 하루 할당량 상한 **[무료]**

키를 만들기 전에 걸어요. 할당량은 키가 아니라 프로젝트 단위예요. 그래서 FE 키로 부르는 장소 사진도 같은 할당량을 같이 써요.

| 대상 | API | 콘솔 할당량 이름(확인 필요) |
| --- | --- | --- |
| Text Search | Places API (New) | `SearchTextRequest` per day |
| Place Photos | Places API (New) | `GetPhotoMediaRequest` per day |
| Routes | Routes API | `ComputeRoutesRequest` per day |

콘솔(공식 방법, [manage-costs](https://developers.google.com/maps/billing-and-pricing/manage-costs)):

1. https://console.cloud.google.com/google/maps-apis/quotas 로 가요.
2. API를 고르고, 위 할당량의 "per day" 줄을 체크해요.
3. 수정 → 새 값(33·80·300) → 요청 제출

gcloud(Cloud Quotas API) — 공식 문서에 Maps 예시가 없어 되는지 확인이 필요해요. 먼저 할당량 ID를 확인해요.

```sh
gcloud quotas info list --service=places.googleapis.com --project="$PROJECT_ID" \
  --format='table(quotaId,metric,refreshInterval)'
gcloud quotas info list --service=routes.googleapis.com --project="$PROJECT_ID" \
  --format='table(quotaId,metric,refreshInterval)'
# 위에서 찾은 하루 단위 quotaId로
gcloud quotas preferences create --project="$PROJECT_ID" --service=places.googleapis.com \
  --quota-id=QUOTA_ID --preferred-value=80 --preference-id=wayvi-text-search-day \
  --justification='Wayvi daily cap'
```

- 왜: 키가 새거나 버그로 호출이 폭주해도 하루 상한에서 멈춰요. 예산 알림은 과금을 멈추지 않아요.
- 상한에 닿으면 그날 남은 시간은 해당 기능이 실패해요.
  - Text Search: 링크 분석 카드의 주소·좌표 보강, `/place-search`
  - Photos: 사진
  - Routes: `GET /routes`
- Routes 상한을 정할 때 알아 둘 것이 있어요. `GET /routes` 한 번이 경로 API를 최대 3번 불러요(대중교통·도보·차량). 하루 33건이면 구간 약 11개예요. Routes는 무료 한도가 커서, 코드 기준으로 300건까지 과금이 없어요(아래 표). 그래서 Routes는 300건을 추천해요.
- 비용: 상한을 거는 것은 무료예요. 상한별 최대 과금은 맨 끝 표에 있어요.
- 되돌리기: 콘솔에서 같은 할당량을 기본값으로 다시 바꿔요. gcloud는 `gcloud quotas preferences update 선호ID --preferred-value=기본값 --service=…`예요.

## 5. 네트워크와 방화벽 **[운영 영향]**

2단계에서 compute API를 켜면 `default` 네트워크와 22번을 전체(`0.0.0.0/0`)에 여는 `default-allow-ssh` 규칙이 자동으로 생겨요.

- **VM은 `wayvi-net`에만 만들어요.** `default` 네트워크에는 아무것도 만들지 않고 비워 두거나 지워요.
- 지우는 명령이에요. `default` 네트워크에 VM이 하나라도 있으면 지워지지 않아요.

```sh
gcloud compute firewall-rules list --filter='network~/default$' --format='value(name)'   # 보통 default-allow-icmp·internal·rdp·ssh 네 개
gcloud compute firewall-rules list --filter='network~/default$' --format='value(name)' |
  xargs -r gcloud compute firewall-rules delete --quiet
gcloud compute networks delete default --quiet
```

- 되돌리기: `gcloud compute networks create default --subnet-mode=auto`. 기본 방화벽 규칙은 다시 생기지 않아요. 필요하면 직접 만들어요.

전용 네트워크를 새로 만들어요.

```sh
gcloud compute networks create wayvi-net --subnet-mode=custom
gcloud compute networks subnets create wayvi-subnet --network=wayvi-net --region="$REGION" --range=10.10.0.0/24
gcloud compute firewall-rules create wayvi-allow-web --network=wayvi-net --direction=INGRESS \
  --action=ALLOW --rules=tcp:80,tcp:443 --source-ranges=0.0.0.0/0 --target-tags=wayvi-web
gcloud compute firewall-rules create wayvi-allow-iap-ssh --network=wayvi-net --direction=INGRESS \
  --action=ALLOW --rules=tcp:22 --source-ranges=35.235.240.0/20 --target-tags=wayvi-web
```

- 왜: Caddy가 받는 HTTPS(443)와 Let's Encrypt 검증·리다이렉트(80)만 열어요. SSH(22)는 IAP 대역에서만 받아요. MySQL(3306)과 앱(8080)은 열지 않아요.
- 비용: 없어요.
- 되돌리기:

```sh
gcloud compute firewall-rules delete wayvi-allow-web wayvi-allow-iap-ssh --quiet
gcloud compute networks subnets delete wayvi-subnet --region="$REGION" --quiet
gcloud compute networks delete wayvi-net --quiet
```

## 6. 고정 IP (Premium) **[비용 발생]**

```sh
gcloud compute addresses create wayvi-ip --region="$REGION" --network-tier=PREMIUM
STATIC_IP=$(gcloud compute addresses describe wayvi-ip --region="$REGION" --format='value(address)')
```

- 왜: IP 인증서와 FE의 `VITE_API_BASE_URL`이 이 주소에 묶여요. VM을 다시 만들어도 주소가 그대로여야 해요.
- 비용: VM에 붙어 있으면 시간당 $0.005(월 약 $3.65)예요. 붙지 않은 채 두면 서울은 시간당 $0.015(월 $10.95)예요. 만들고 바로 VM(14단계)까지 진행해요. 출처: [network-pricing](https://docs.cloud.google.com/vpc/network-pricing)
- 되돌리기: `gcloud compute addresses delete wayvi-ip --region="$REGION" --quiet` (VM에서 떼거나 VM을 지운 뒤)

## 7. 서비스 계정 두 개 **[무료]**

```sh
gcloud iam service-accounts create wayvi-vm --display-name="Wayvi VM runtime"
gcloud iam service-accounts create wayvi-deploy --display-name="Wayvi GitHub Actions deploy"
gcloud projects add-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$VM_SA" \
  --role=roles/logging.logWriter --condition=None
gcloud projects add-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$VM_SA" \
  --role=roles/monitoring.metricWriter --condition=None
```

- 왜: VM 런타임 계정과 배포용 계정을 나눠요.
  - VM 런타임 계정은 Ops Agent가 로그·지표를 보내는 권한만 프로젝트 단위로 받아요.
  - Secret·버킷·이미지 권한은 각 리소스를 만들 때 리소스 단위로 줘요(8~12단계).
- 비용: 없어요.
- 되돌리기:

```sh
gcloud projects remove-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$VM_SA" --role=roles/logging.logWriter --condition=None
gcloud projects remove-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$VM_SA" --role=roles/monitoring.metricWriter --condition=None
gcloud iam service-accounts delete "$VM_SA" --quiet
gcloud iam service-accounts delete "$DEPLOY_SA" --quiet
```

## 8. Artifact Registry 저장소와 정리 정책 **[비용 발생]**

```sh
gcloud artifacts repositories create wayvi --repository-format=docker --location="$REGION" \
  --description="Wayvi backend images"
cat > /tmp/wayvi-ar-cleanup.json <<'EOF'
[
  {"name": "keep-recent-3", "action": {"type": "Keep"},
   "mostRecentVersions": {"packageNamePrefixes": ["backend"], "keepCount": 3}},
  {"name": "delete-older", "action": {"type": "Delete"}, "condition": {"tagState": "any"}}
]
EOF
gcloud artifacts repositories set-cleanup-policies wayvi --location="$REGION" \
  --policy=/tmp/wayvi-ar-cleanup.json --no-dry-run
gcloud artifacts repositories add-iam-policy-binding wayvi --location="$REGION" \
  --member="serviceAccount:$DEPLOY_SA" --role=roles/artifactregistry.writer
gcloud artifacts repositories add-iam-policy-binding wayvi --location="$REGION" \
  --member="serviceAccount:$VM_SA" --role=roles/artifactregistry.reader
```

- 왜: GitHub Actions가 이미지를 올리고 VM이 다이제스트로 받아요.
  - 최근 3개만 남겨요. `deploy.sh`의 자동 롤백은 직전 이미지 하나만 쓰고, VM에도 받아 둔 사본이 있어요.
  - Keep 규칙이 Delete보다 먼저 적용돼요. 정리는 하루 한 번쯤 돌아요.
  - VM의 `/etc/wayvi/image-repository` 값은 `asia-northeast3-docker.pkg.dev/$PROJECT_ID/wayvi/backend`예요.
- 비용: 0.5GiB까지 무료, 그 뒤 GiB·월 약 $0.10예요. 이미지 3개면 월 $0.1 안쪽이에요. 출처: [artifact-registry/pricing](https://cloud.google.com/artifact-registry/pricing)
- 되돌리기: `gcloud artifacts repositories delete wayvi --location="$REGION" --quiet` (이미지도 같이 지워져요)

## 9. 버킷 두 개 **[비용 발생] [운영 영향]**

### 사진 버킷 (공개 읽기)

코드(`GoogleCloudStorageClient`)는 `ifGenerationMatch=0`으로 새 객체만 올려요. 그러고는 `https://storage.googleapis.com/버킷/이름` 주소를 카드에 저장해요. 브라우저가 이 주소를 로그인 없이 열어야 해서 공개 읽기가 필요해요. 서버는 읽거나 지우지 않아요.

```sh
gcloud storage buckets create "gs://$PHOTO_BUCKET" --location="$REGION" \
  --uniform-bucket-level-access --no-public-access-prevention
# 목록 보기 없이 객체 읽기만 공개해요(objectViewer는 목록까지 열려요).
gcloud storage buckets add-iam-policy-binding "gs://$PHOTO_BUCKET" \
  --member=allUsers --role=roles/storage.legacyObjectReader
gcloud storage buckets add-iam-policy-binding "gs://$PHOTO_BUCKET" \
  --member="serviceAccount:$VM_SA" --role=roles/storage.objectCreator
```

### 백업 버킷 (비공개, 30일 뒤 삭제, 소프트 삭제 7일)

```sh
gcloud storage buckets create "gs://$BACKUP_BUCKET" --location="$REGION" \
  --uniform-bucket-level-access --public-access-prevention --soft-delete-duration=7d
cat > /tmp/wayvi-backup-lifecycle.json <<'EOF'
{"rule": [{"action": {"type": "Delete"}, "condition": {"age": 30}}]}
EOF
gcloud storage buckets update "gs://$BACKUP_BUCKET" --lifecycle-file=/tmp/wayvi-backup-lifecycle.json
# gcloud storage cp는 올리기 전에 대상 객체 확인(get)과 버킷 조회(list)를 해서 objectCreator만으로는 실패해요.
gcloud iam roles create wayviBackupWriter --project="$PROJECT_ID" --title="Wayvi backup writer" \
  --permissions=storage.objects.create,storage.objects.get,storage.objects.list --stage=GA
# 역할을 만든 직후에는 "does not exist in the resource's hierarchy"로 실패할 수 있어요. 1~2분 뒤 다시 실행해요.
gcloud storage buckets add-iam-policy-binding "gs://$BACKUP_BUCKET" \
  --member="serviceAccount:$VM_SA" --role="projects/$PROJECT_ID/roles/wayviBackupWriter"
```

- 왜:
  - 사진 버킷: 카드 사진(`POST /images`, 외부 사진 옮기기)을 담아요. `runtime.env`의 `GCS_BUCKET`이에요.
  - 백업 버킷: 매일 MySQL 덤프를 담아요.
    - VM에는 사용자 지정 역할 `wayviBackupWriter`(`storage.objects.create`·`get`·`list`)만 버킷 단위로 줘요.
    - `storage.objects.delete`가 없어서 VM은 백업을 지우거나 같은 이름으로 덮어쓸 수 없어요. VM이 털려도 지난 백업은 남아요.
    - `objects.get`이 있어서 `restore-mysql.sh`가 VM에서 백업을 바로 내려받을 수 있어요. 복구용 권한을 따로 주지 않아요.
- 2026-12-23 실제 VM에서 확인했어요. `roles/storage.objectCreator`만 주면 `gcloud storage cp`가 올리기 전에 `storage.objects.get`, 이어서 `storage.objects.list`를 요구하며 실패했어요.
- 비용:
  - Standard 저장은 서울 GiB·월 $0.023예요.
  - 사진·백업 합쳐 수 GiB 이하면 월 $0.1 안쪽이에요. 출처: [storage/pricing](https://cloud.google.com/storage/pricing)
  - 사진을 내려받는 트래픽은 14단계 VM 트래픽과 같은 인터넷 전송 요금이에요.
- 되돌리기:

```sh
gcloud storage rm --recursive "gs://$PHOTO_BUCKET"    # 카드 사진이 모두 사라져요
gcloud storage buckets remove-iam-policy-binding "gs://$BACKUP_BUCKET" \
  --member="serviceAccount:$VM_SA" --role="projects/$PROJECT_ID/roles/wayviBackupWriter"
gcloud storage rm --recursive "gs://$BACKUP_BUCKET"   # 백업이 모두 사라져요
gcloud iam roles delete wayviBackupWriter --project="$PROJECT_ID"   # 7일 안에는 undelete 가능
```

## 10. 자동 생성 Secret **[비용 발생]**

값을 화면에 찍지 않고 `openssl rand` 출력을 바로 넘겨요. `tr -d '\n'`으로 끝 줄바꿈을 지워요. `fetch-secrets.sh`는 한 줄 값만 받고, DB 비밀번호는 영문·숫자 24자 이상만 받아요.

```sh
for name in DB_PASSWORD MYSQL_ROOT_PASSWORD JWT_SECRET; do
  openssl rand -hex 32 | tr -d '\n' |
    gcloud secrets create "$name" --replication-policy=user-managed --locations="$REGION" --data-file=-
  gcloud secrets add-iam-policy-binding "$name" \
    --member="serviceAccount:$VM_SA" --role=roles/secretmanager.secretAccessor
done
```

- 왜: 사람이 고르지 않은 무작위 값을 써요.
  - `DB_PASSWORD`는 앱 DB 계정 `reeltrip`의 비밀번호예요.
  - `MYSQL_ROOT_PASSWORD`는 MySQL 컨테이너만 읽어요.
  - `JWT_SECRET`은 64자라 HS256 최소 길이(32바이트)를 넘어요.
  - VM 런타임 계정에는 Secret마다 따로 읽기 권한을 줘요.
- 비용: 활성 버전 6개까지 무료, 그 뒤 버전·월 약 $0.06예요. 읽기는 월 1만 번까지 무료예요. 이 문서의 Secret 8개면 월 약 $0.12예요. 출처: [secret-manager/pricing](https://cloud.google.com/secret-manager/pricing)
- 되돌리기: `gcloud secrets delete 이름 --quiet`. 지우면 VM의 `fetch-secrets.sh`가 실패해요. 이미 받아 둔 `/etc/wayvi/*.env`는 그대로예요.

## 11. API 키 **[운영 영향]**

키 문자열은 화면에 찍지 않고 바로 Secret에 넣어요. Secret이 이미 있으면 새 버전으로 넣어요.

`api-keys create`는 `--format=none`을 줘도 완료 결과(`keyString` 포함)를 표준 에러로 찍어서 세 줄 모두 `>/dev/null 2>&1`로 버려요. 만들기에 실패하면 오류도 안 보이니, 다음 줄의 `key_name_of`가 비어 `put_key_secret`이 실패하는 것으로 알아요.

```sh
# 키 문자열을 Secret에 넣는 공통 함수: 처음이면 create, 있으면 versions add
put_key_secret() {
  local secret=$1 key_name=$2
  gcloud services api-keys get-key-string "$key_name" --format='value(keyString)' | tr -d '\n' |
    if gcloud secrets describe "$secret" --quiet >/dev/null 2>&1 </dev/null; then
      gcloud secrets versions add "$secret" --data-file=-
    else
      gcloud secrets create "$secret" --replication-policy=user-managed --locations="$REGION" --data-file=-
    fi
  gcloud secrets add-iam-policy-binding "$secret" \
    --member="serviceAccount:$VM_SA" --role=roles/secretmanager.secretAccessor
}
key_name_of() { gcloud services api-keys list --filter="displayName=$1" --format='value(name)' --limit=1; }
```

### 11-1. `YOUTUBE_API_KEY` (YouTube Data API만)

```sh
gcloud services api-keys create --display-name=wayvi-youtube \
  --api-target=service=youtube.googleapis.com --allowed-ips="$STATIC_IP" >/dev/null 2>&1
put_key_secret YOUTUBE_API_KEY "$(key_name_of wayvi-youtube)"
```

### 11-2. 백엔드 Maps 키 → Secret `GOOGLE_MAPS_API_KEY` (Places API (New)·Routes API만)

Secret 이름은 코드가 읽는 환경 변수 이름(`GOOGLE_MAPS_API_KEY`, `GooglePlacesClient`·`GoogleRoutesClient`·`GooglePlacePhotoClient`)과 같아요.

```sh
gcloud services api-keys create --display-name=wayvi-maps-backend \
  --api-target=service=places.googleapis.com --api-target=service=routes.googleapis.com \
  --allowed-ips="$STATIC_IP" >/dev/null 2>&1
put_key_secret GOOGLE_MAPS_API_KEY "$(key_name_of wayvi-maps-backend)"
```

- 서버 키 두 개에 `--allowed-ips`로 VM 고정 IP를 걸었어요. 지시에는 없던 제한이에요.
  - 키가 새도 다른 곳에서 못 써요. 대신 로컬 개발에서는 이 키를 쓸 수 없어요.
  - 빼려면 `--allowed-ips` 줄만 지워요. API 키 제한은 IP·리퍼러·앱 가운데 한 종류만 걸 수 있어요.

### 11-3. 프론트 Maps 키 (Maps JavaScript·Places만, HTTP 리퍼러 제한)

운영 FE 주소는 `https://frontdoor-eight-gray.vercel.app`이에요(Frontdoor 저장소의 GitHub 홈페이지 주소, 이 레포 `docs/deployment.md`의 CORS 값). 미리보기 주소는 Vercel이 `frontdoor-<해시>-<팀>.vercel.app`, `frontdoor-git-<브랜치>-<팀>.vercel.app` 모양으로 만들어요.

```sh
gcloud services api-keys create --display-name=wayvi-maps-frontend \
  --api-target=service=maps-backend.googleapis.com --api-target=service=places.googleapis.com \
  --allowed-referrers="http://localhost:5173/*,https://frontdoor-eight-gray.vercel.app/*,https://frontdoor-*.vercel.app/*" >/dev/null 2>&1
```

- 이 키는 Secret이 아니라 브라우저에 그대로 나가는 값이에요.
- 주인이 아래로 값을 확인해 Vercel의 `VITE_GOOGLE_MAPS_API_KEY`(0-3)에 붙여 넣어요. 터미널 기록이 남는 곳에서는 실행하지 않아요.

```sh
gcloud services api-keys get-key-string "$(key_name_of wayvi-maps-frontend)" --format='value(keyString)'
```

- 확인 필요: 미리보기 패턴 `frontdoor-*.vercel.app`은 다른 팀의 `frontdoor-…` 프로젝트도 받아요. Vercel 팀 이름을 알면 `https://frontdoor-*-팀이름.vercel.app/*`로 좁혀요. Frontdoor 저장소에는 팀 이름이 적혀 있지 않아요.

- 왜: 키마다 쓸 수 있는 API를 하나둘로 묶어요. 그래야 키가 새도 다른 유료 API를 못 불러요.
- 비용: 키 자체는 무료예요. 과금은 호출량이고 상한은 4단계예요. FE 지도 로드(Dynamic Maps)는 월 1만 건 무료, 그 뒤 1,000건당 $7예요. 이 문서는 지도 로드에 상한을 걸지 않았어요. 필요하면 4단계와 같은 화면에서 Maps JavaScript API에도 하루 상한을 걸어요.
- 되돌리기:

```sh
gcloud services api-keys delete "$(key_name_of wayvi-maps-frontend)"   # 30일 안에는 undelete 가능
gcloud services api-keys delete "$(key_name_of wayvi-maps-backend)"
gcloud services api-keys delete "$(key_name_of wayvi-youtube)"
```

## 12. 주인이 값을 넣는 Secret **[비용 발생]**

`GEMINI_API_KEY`, `MAIL_USERNAME`, `MAIL_PASSWORD`는 주인이 직접 입력해요. `read -rs`라 화면에 나오지 않고 셸 기록에도 남지 않아요.

```sh
for name in GEMINI_API_KEY MAIL_USERNAME MAIL_PASSWORD; do
  IFS= read -rs -p "$name 값: " value; printf '\n'
  if gcloud secrets describe "$name" --quiet >/dev/null 2>&1; then
    printf '%s' "$value" | gcloud secrets versions add "$name" --data-file=-
  else
    printf '%s' "$value" | gcloud secrets create "$name" --replication-policy=user-managed --locations="$REGION" --data-file=-
  fi
  unset value
  gcloud secrets add-iam-policy-binding "$name" \
    --member="serviceAccount:$VM_SA" --role=roles/secretmanager.secretAccessor
done
```

- 왜: 외부에서 받은 값이에요. `GEMINI_API_KEY`는 AI Studio, `MAIL_USERNAME`·`MAIL_PASSWORD`는 Gmail 계정과 앱 비밀번호예요.
- 비용: 10단계에 포함돼요.
- 되돌리기: `gcloud secrets delete 이름 --quiet`

## 13. GitHub Actions WIF와 배포 계정 권한 (1) **[운영 영향]**

```sh
gcloud iam workload-identity-pools create github --location=global --display-name="GitHub Actions"
gcloud iam workload-identity-pools providers create-oidc backend --location=global \
  --workload-identity-pool=github --display-name="Reeltrip/Backend" \
  --issuer-uri=https://token.actions.githubusercontent.com \
  --attribute-mapping=google.subject=assertion.sub,attribute.repository=assertion.repository,attribute.ref=assertion.ref \
  --attribute-condition="assertion.repository=='Reeltrip/Backend'"
gcloud iam service-accounts add-iam-policy-binding "$DEPLOY_SA" --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/github/attribute.repository/Reeltrip/Backend"
WIF_PROVIDER="projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/github/providers/backend"
```

- 왜: 키 파일 없이 `Reeltrip/Backend` 저장소의 워크플로만 배포 계정이 될 수 있게 해요.
  - `deploy-vm.yml`은 `main`에서만, `production` 환경 승인을 거쳐 돌아요.
  - 저장소 이름이 다른 계정에 다시 쓰이는 경우까지 막으려면 조건에 `&& assertion.repository_owner_id=='숫자'`를 더해요. 숫자는 `gh api orgs/Reeltrip --jq .id`로 확인해요.
- 비용: 없어요.
- 되돌리기:

```sh
gcloud iam service-accounts remove-iam-policy-binding "$DEPLOY_SA" --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/projects/$PROJECT_NUMBER/locations/global/workloadIdentityPools/github/attribute.repository/Reeltrip/Backend"
gcloud iam workload-identity-pools providers delete backend --location=global --workload-identity-pool=github --quiet
gcloud iam workload-identity-pools delete github --location=global --quiet
```

## 14. VM **[비용 발생] [운영 영향]**

```sh
gcloud compute instances create wayvi-vm --zone="$ZONE" \
  --machine-type=e2-small \
  --image-family=debian-13 --image-project=debian-cloud \
  --boot-disk-type=pd-balanced --boot-disk-size=20GB --boot-disk-device-name=wayvi-vm \
  --network=wayvi-net --subnet=wayvi-subnet --address=wayvi-ip --network-tier=PREMIUM \
  --tags=wayvi-web \
  --service-account="$VM_SA" --scopes=cloud-platform \
  --metadata=enable-oslogin=TRUE \
  --shielded-secure-boot --shielded-vtpm --shielded-integrity-monitoring
```

- 왜: 앱과 MySQL을 같이 띄울 VM이에요. [deployment-vm.md](deployment-vm.md) 기준이에요.
  - Debian 13 공개 이미지(`debian-13`, `debian-cloud`)에는 gcloud CLI가 기본 설치돼 있어요. 출처: [os-details](https://docs.cloud.google.com/compute/docs/images/os-details)
  - scope는 `cloud-platform`으로 두고, 실제 권한은 서비스 계정 IAM으로 좁혀요.
  - OS Login을 켜서 SSH 권한을 IAM으로 관리해요.
- 비용:
  - e2-small: 서울 월 $15.69예요.
  - pd-balanced 20GB: 서울 월 $2.60예요. 출처: [disks-image-pricing](https://cloud.google.com/compute/disks-image-pricing)
  - 인터넷 전송(Premium): 한국으로 나가는 트래픽은 GiB당 $0.19예요(첫 1,024GiB 구간). 월 5GiB면 약 $1이에요.
- 되돌리기: `gcloud compute instances delete wayvi-vm --zone="$ZONE" --quiet` (부트 디스크와 MySQL 데이터도 같이 지워져요. 먼저 18단계 백업을 확인해요)

## 15. 배포 계정 권한 (2): VM에 배포 **[운영 영향]**

`deploy-vm.yml`은 `gcloud compute ssh 이름 --tunnel-through-iap --ssh-key-expire-after=10m --command="sudo -n /opt/wayvi/scripts/vm/deploy.sh …"`을 실행해요. 이 명령에 필요한 것만 줘요.

```sh
# 이 VM에만: OS Login으로 들어가 sudo
gcloud compute instances add-iam-policy-binding wayvi-vm --zone="$ZONE" \
  --member="serviceAccount:$DEPLOY_SA" --role=roles/compute.osAdminLogin
# VM에 붙은 서비스 계정을 쓰는 VM에 OS Login으로 들어가려면 필요해요
gcloud iam service-accounts add-iam-policy-binding "$VM_SA" \
  --member="serviceAccount:$DEPLOY_SA" --role=roles/iam.serviceAccountUser
# IAP TCP 터널
gcloud projects add-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$DEPLOY_SA" \
  --role=roles/iap.tunnelResourceAccessor --condition=None
# gcloud compute ssh가 VM 정보를 읽는 데 필요한 두 권한만
gcloud iam roles create wayviDeploySsh --project="$PROJECT_ID" --title="Wayvi deploy ssh lookup" \
  --permissions=compute.instances.get,compute.projects.get --stage=GA
gcloud projects add-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$DEPLOY_SA" \
  --role="projects/$PROJECT_ID/roles/wayviDeploySsh" --condition=None
```

- 왜: 배포 계정은 이미지 올리기(8단계)와 이 VM에 들어가 `deploy.sh`를 실행하는 것만 할 수 있어요. VM을 만들거나 지우거나 설정을 바꿀 수 없어요.
- 확인 필요: 첫 실행에서 `gcloud compute ssh`가 다른 권한을 요구하면 오류에 나온 권한만 `wayviDeploySsh`에 더해요. 예를 들어 OS Login 키 등록에 `compute.instances.osAdminLogin` 외 권한이 필요할 수 있어요.
- `roles/iap.tunnelResourceAccessor`는 프로젝트 단위예요. 프로젝트에 VM이 이것 하나라 범위가 같아요.
- 비용: 없어요.
- 되돌리기:

```sh
gcloud compute instances remove-iam-policy-binding wayvi-vm --zone="$ZONE" --member="serviceAccount:$DEPLOY_SA" --role=roles/compute.osAdminLogin
gcloud iam service-accounts remove-iam-policy-binding "$VM_SA" --member="serviceAccount:$DEPLOY_SA" --role=roles/iam.serviceAccountUser
gcloud projects remove-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$DEPLOY_SA" --role=roles/iap.tunnelResourceAccessor --condition=None
gcloud projects remove-iam-policy-binding "$PROJECT_ID" --member="serviceAccount:$DEPLOY_SA" --role="projects/$PROJECT_ID/roles/wayviDeploySsh" --condition=None
gcloud iam roles delete wayviDeploySsh --project="$PROJECT_ID"
```

## 16. 스냅샷 일정 (매일, 7개 보관) **[비용 발생]**

```sh
gcloud compute resource-policies create snapshot-schedule wayvi-daily --region="$REGION" \
  --daily-schedule --start-time=18:00 --max-retention-days=7 \
  --on-source-disk-delete=keep-auto-snapshots --storage-location="$REGION"
gcloud compute disks add-resource-policies wayvi-vm --zone="$ZONE" --resource-policies=wayvi-daily
```

- 왜: VM 디스크 전체를 하루 한 번 떠 둬요. `--start-time`은 UTC라 18:00 UTC는 03:00 KST예요. 04:00 KST의 MySQL 백업과 겹치지 않아요.
  - 실행 중인 MySQL을 그대로 뜨는 스냅샷이라 DB는 "갑자기 꺼진 상태"로 남아요. InnoDB가 다시 맞추긴 하지만, DB 복구는 MySQL 덤프 백업이 기본이에요.
- 비용: 서울 표준 스냅샷 GiB·월 $0.064예요. 증분이라 7개 합쳐 약 10GiB로 잡으면 월 약 $0.64예요.
- 되돌리기:

```sh
gcloud compute disks remove-resource-policies wayvi-vm --zone="$ZONE" --resource-policies=wayvi-daily
gcloud compute resource-policies delete wayvi-daily --region="$REGION"
gcloud compute snapshots list --filter="sourceDisk~wayvi-vm" --format='value(name)'   # 남은 스냅샷은 따로 지워요
```

## 17. GitHub 변수 **[운영 영향]**

`deploy-vm.yml`이 읽는 이름 그대로예요. `production` 환경에 넣거나 저장소 변수로 넣어요. 둘 다 있으면 환경 값이 먼저예요.

```sh
gh variable set GCP_PROJECT_ID --repo Reeltrip/Backend --env production --body "$PROJECT_ID"
gh variable set AR_REPOSITORY --repo Reeltrip/Backend --env production --body wayvi
gh variable set VM_NAME --repo Reeltrip/Backend --env production --body wayvi-vm
gh variable set VM_ZONE --repo Reeltrip/Backend --env production --body "$ZONE"
gh variable set WIF_PROVIDER --repo Reeltrip/Backend --env production --body "$WIF_PROVIDER"
gh variable set DEPLOY_SERVICE_ACCOUNT --repo Reeltrip/Backend --env production --body "$DEPLOY_SA"
# 아래는 저장소 변수예요. 작업의 if가 environment 적용 전에 평가돼서 환경 변수로는 읽히지 않아요.
gh variable set VM_DEPLOY_ENABLED --repo Reeltrip/Backend --body true
```

- 왜: 워크플로는 이 값으로 이미지 경로(`$GCP_REGION-docker.pkg.dev/$GCP_PROJECT_ID/$AR_REPOSITORY/backend`)를 만들어요. 그다음 VM에 접속해요. `GCP_REGION`은 워크플로에 `asia-northeast3`으로 고정돼 있어요.
- `VM_DEPLOY_ENABLED=true`는 VM 준비(18단계)를 마친 뒤에 넣어요. 그 전에 워크플로를 돌리면 VM에 `deploy.sh`가 없어 실패해요.
- 비용: 없어요.
- 되돌리기: `gh variable delete 이름 --repo Reeltrip/Backend [--env production]`. 배포만 막으려면 `VM_DEPLOY_ENABLED`를 지워요.

## 18. 첫 배포 **[운영 영향]**

VM 안에서 하는 일은 [deployment-vm.md](deployment-vm.md) "처음 설정"과 같아요. 여기서는 순서만 적어요.

```sh
gcloud compute ssh wayvi-vm --zone="$ZONE" --tunnel-through-iap
# --- VM 안 ---
sudo git clone https://github.com/Reeltrip/Backend.git /opt/wayvi
sudo /opt/wayvi/scripts/vm/bootstrap.sh STATIC_IP OWNER_EMAIL   # 스왑·Docker·Caddy·Ops Agent·폴더·IP 인증서
printf 'asia-northeast3-docker.pkg.dev/%s/wayvi/backend\n' PROJECT_ID | sudo tee /etc/wayvi/image-repository >/dev/null
sudo nano /etc/wayvi/runtime.env    # CORS_ALLOWED_ORIGINS·SHARE_BASE_URL=https://frontdoor-eight-gray.vercel.app, GCS_BUCKET=사진 버킷
sudo /opt/wayvi/scripts/vm/fetch-secrets.sh PROJECT_ID \
  DB_PASSWORD=DB_PASSWORD:1 MYSQL_ROOT_PASSWORD=MYSQL_ROOT_PASSWORD:1 JWT_SECRET=JWT_SECRET:1 \
  YOUTUBE_API_KEY=YOUTUBE_API_KEY:1 GEMINI_API_KEY=GEMINI_API_KEY:1 GOOGLE_MAPS_API_KEY=GOOGLE_MAPS_API_KEY:1 \
  MAIL_USERNAME=MAIL_USERNAME:1 MAIL_PASSWORD=MAIL_PASSWORD:1
sudo /opt/wayvi/scripts/vm/init-mysql.sh
printf 'BACKUP_BUCKET=%s\n' BACKUP_BUCKET | sudo tee /etc/wayvi/backup.env >/dev/null && sudo chmod 0600 /etc/wayvi/backup.env
sudo systemctl enable --now wayvi-backup.timer
exit
# --- 내 컴퓨터 ---
gh variable set VM_DEPLOY_ENABLED --repo Reeltrip/Backend --body true
gh workflow run deploy-vm.yml --repo Reeltrip/Backend --ref main
gh run watch --repo Reeltrip/Backend
curl -fsS "https://$STATIC_IP/actuator/health"    # {"status":"UP"}
```

- Artifact Registry 인증은 root 계정 하나로 맞춰요.
  - `deploy-vm.yml`은 배포 계정(OS Login 사용자)으로 들어가 `sudo -n deploy.sh`를 실행해요. sudo가 HOME을 `/root`로 바꿔서 `docker pull`은 root의 `/root/.docker/config.json`을 읽어요. Debian 13 sudo 1.9.16에서 확인했어요.
  - `bootstrap.sh`도 `sudo`(root)로 실행하고, `HOME=/root gcloud auth configure-docker asia-northeast3-docker.pkg.dev`로 같은 파일에 써요.
  - `bootstrap.sh`를 `sudo` 없이 실행하거나 다른 사용자로 `gcloud auth configure-docker`를 따로 실행하면 그 사용자 파일에만 기록돼요. 그러면 배포 때 인증 오류가 나요.
  - `deploy.sh`는 받기 전에 이 설정이 있는지 확인하고, 없으면 멈춰요.
- `bootstrap.sh`를 실행할 때 IP 인증서가 발급돼요. 80·443 방화벽(5단계)과 고정 IP(6단계)가 VM에 붙어 있어야 해요.
- `deploy-vm.yml`은 `main`에서만 돌아요. PR #105·#107이 `main`에 합쳐진 뒤에 실행해요. `production` 환경 승인이 있으면 승인해요.
- 첫 백업은 `sudo systemctl start wayvi-backup.service && journalctl -t wayvi-backup -n 5`로 바로 확인해요.
- 비용: 없어요(앞 단계 리소스를 써요).
- 되돌리기: VM 안에서 `sudo docker compose --project-name wayvi --file /opt/wayvi/deploy/vm/compose.yml down`. 데이터 폴더 `/var/lib/wayvi/mysql`은 남아요.

## 19. 업타임 체크와 알림 다섯 가지 **[무료]**

인증서가 발급된 뒤(18단계)에 만들어요. 알림 채널·정책 명령이 `gcloud beta`라서 먼저 `gcloud components install beta --quiet`를 실행해요.

```sh
CHANNEL=$(gcloud beta monitoring channels create --display-name="wayvi owner" --type=email \
  --channel-labels=email_address="$OWNER_EMAIL" --format='value(name)')
gcloud monitoring uptime create wayvi-health \
  --resource-type=uptime-url --resource-labels=host="$STATIC_IP",project_id="$PROJECT_ID" \
  --protocol=https --port=443 --path=/actuator/health --validate-ssl=true \
  --period=5 --timeout=10 --matcher-content='"status":"UP"' --matcher-type=contains-string
CHECK_ID=$(gcloud monitoring uptime list-configs --filter='displayName=wayvi-health' --format='value(name)' | sed 's#.*/##')
mkdir -p /tmp/wayvi-alerts
```

알림 정책 파일 다섯 개예요. `CHANNEL`, `CHECK_ID`를 넣어 만들어요.

```sh
cat > /tmp/wayvi-alerts/1-uptime.json <<EOF
{"displayName": "wayvi 업타임 실패", "combiner": "OR", "notificationChannels": ["$CHANNEL"],
 "conditions": [{"displayName": "/actuator/health 실패",
   "conditionThreshold": {
     "filter": "metric.type=\"monitoring.googleapis.com/uptime_check/check_passed\" AND metric.label.check_id=\"$CHECK_ID\" AND resource.type=\"uptime_url\"",
     "aggregations": [{"alignmentPeriod": "1200s", "perSeriesAligner": "ALIGN_NEXT_OLDER",
       "crossSeriesReducer": "REDUCE_COUNT_FALSE", "groupByFields": ["resource.label.host"]}],
     "comparison": "COMPARISON_GT", "thresholdValue": 1, "duration": "60s"}}]}
EOF
cat > /tmp/wayvi-alerts/2-cert.json <<EOF
{"displayName": "wayvi 인증서 만료 2.5일 미만", "combiner": "OR", "notificationChannels": ["$CHANNEL"],
 "conditions": [{"displayName": "인증서 남은 기간 < 2.5일",
   "conditionThreshold": {
     "filter": "metric.type=\"monitoring.googleapis.com/uptime_check/time_until_ssl_cert_expires\" AND metric.label.check_id=\"$CHECK_ID\" AND resource.type=\"uptime_url\"",
     "aggregations": [{"alignmentPeriod": "1200s", "perSeriesAligner": "ALIGN_NEXT_OLDER",
       "crossSeriesReducer": "REDUCE_MIN", "groupByFields": ["resource.label.host"]}],
     "comparison": "COMPARISON_LT", "thresholdValue": 2.5, "duration": "600s"}}]}
EOF
cat > /tmp/wayvi-alerts/3-backup.json <<EOF
{"displayName": "wayvi 백업 실패", "combiner": "OR", "notificationChannels": ["$CHANNEL"],
 "alertStrategy": {"notificationRateLimit": {"period": "3600s"}, "autoClose": "604800s"},
 "conditions": [{"displayName": "wayvi-backup FAILED 로그",
   "conditionMatchedLog": {"filter": "resource.type=\"gce_instance\" AND \"wayvi-backup FAILED\""}}]}
EOF
cat > /tmp/wayvi-alerts/4-memory.json <<EOF
{"displayName": "wayvi 가용 메모리 256MB 미만 10분", "combiner": "OR", "notificationChannels": ["$CHANNEL"],
 "conditions": [{"displayName": "free+cached+buffered < 256MiB",
   "conditionPrometheusQueryLanguage": {
     "query": "sum by (instance_id) (agent_googleapis_com:memory_bytes_used{monitored_resource=\"gce_instance\",state=~\"free|cached|buffered\"}) < 268435456",
     "duration": "600s", "evaluationInterval": "60s"}}]}
EOF
cat > /tmp/wayvi-alerts/5-oom.json <<EOF
{"displayName": "wayvi OOM", "combiner": "OR", "notificationChannels": ["$CHANNEL"],
 "alertStrategy": {"notificationRateLimit": {"period": "300s"}, "autoClose": "604800s"},
 "conditions": [{"displayName": "OOM 로그 1건 이상",
   "conditionMatchedLog": {"filter": "resource.type=\"gce_instance\" AND (\"Out of memory\" OR \"oom-kill\" OR \"Memory cgroup out of memory\" OR \"Terminating due to java.lang.OutOfMemoryError\")"}}]}
EOF
for f in /tmp/wayvi-alerts/*.json; do gcloud beta monitoring policies create --policy-from-file="$f"; done
```

| 알림 | 기준 | 받으면 |
| --- | --- | --- |
| 업타임 실패 | `/actuator/health`가 여러 지역에서 실패 | `journalctl -t wayvi-backend`, `docker ps` 확인 |
| 인증서 | 남은 기간 2.5일 미만. Caddy는 80시간(3.3일) 남았을 때 갱신해요 | `journalctl -u caddy` |
| 백업 실패 | `wayvi-backup FAILED` 1건 | `journalctl -t wayvi-backup` 보고 수동 실행 |
| 메모리 | free+cached+buffered가 256MiB 미만으로 10분 | e2-medium으로 올려요 |
| OOM | 커널·컨테이너·JVM OOM 로그 1건 | e2-medium으로 올려요 |

- 왜: [deployment-vm.md](deployment-vm.md) "감시 기준"을 실제 알림으로 만들어요. 로그 필터는 필드 이름에 기대지 않게 문구 검색으로 썼어요.
- 확인 필요:
  - 메모리 쿼리는 `MemAvailable`의 근사예요. Ops Agent에는 같은 지표가 없어요.
  - PromQL 지표 이름(`agent_googleapis_com:memory_bytes_used`)은 Metrics Explorer에서 한 번 확인해요.
  - `gcloud monitoring uptime create`의 플래그는 `--help`로 확인해요.
- 비용:
  - 업타임 체크는 프로젝트당 월 100만 번까지 무료예요. 5분 간격이면 월 수만 번이에요.
  - 알림 요금은 2027-09-01 이전에는 받지 않아요.
  - Ops Agent 지표는 결제 계정당 월 150MiB까지 무료예요. 로그는 프로젝트당 월 50GiB까지 무료예요.
  - 출처: [stackdriver/pricing](https://cloud.google.com/stackdriver/pricing)
- 되돌리기:

```sh
gcloud beta monitoring policies list --filter='displayName~^wayvi' --format='value(name)' |
  xargs -r -n1 gcloud beta monitoring policies delete --quiet
gcloud monitoring uptime delete "$CHECK_ID" --quiet
gcloud beta monitoring channels delete "$CHANNEL" --quiet
```

## 20. Vercel 전환

0-3을 이때 해요. 바꾼 뒤 FE에서 가입 → 링크 분석 → 카드 저장 → 계획 → 경로를 한 번 지나가 봐요.

## 월 비용

인프라(Maps 제외, 서울 단가):

| 항목 | 월 |
| --- | --- |
| e2-small | $15.69 |
| pd-balanced 20GB | $2.60 |
| 고정 IP(사용 중, $0.005 × 730시간) | $3.65 |
| 인터넷 전송 5GiB(한국행 $0.19/GiB) | $0.95 |
| 스냅샷 7개(약 10GiB × $0.064) | $0.64 |
| Secret 8개(무료 6개 초과 2개 × $0.06) | $0.12 |
| Artifact Registry(약 1GiB, 무료 0.5GiB 초과 × $0.10) | $0.05 |
| 버킷 두 개(약 1GiB × $0.023) | $0.02 |
| 업타임·알림·Ops Agent·로그 | 무료 한도 안 |
| **합계** | **약 $23.72** (예산의 인프라 몫 $25) |

- 인터넷 전송·스냅샷·저장 용량은 사용량 가정이에요. 전송량이 늘면 GiB당 $0.19씩 늘어요.

Maps 하루 상한별 월 최대 과금(31일, 세 할당량이 매일 꽉 찬다고 가정):

- Text Search Enterprise: 1,000건당 $35, 월 1,000건 무료
- Place Photos: 1,000건당 $7, 월 1,000건 무료
- Routes Compute Routes([sku-details/routes](https://developers.google.com/maps/billing-and-pricing/sku-details/routes)):
  - Essentials: 1,000건당 $5, 월 1만 건 무료
  - Pro: 1,000건당 $10, 월 5,000건 무료. `routingPreference=TRAFFIC_AWARE`일 때예요.
- 코드(`GoogleRoutesClient`)가 Pro로 내는 요청은 출발 시각이 있는 차량(DRIVE) 요청뿐이에요. 대중교통·도보 요청은 Essentials예요. 한 구간에 대중교통·도보는 항상 부르고 차량은 많아야 한 번이라 Pro는 전체의 1/3 이하예요. 아래 "최악"은 모두 Pro라고 친 값이에요.

| 하루 상한 | 월 건수 | Text Search | Place Photos | Routes (코드 기준 / 최악) | Maps 합계 (최악) | 예산 금액 |
| --- | --- | --- | --- | --- | --- | --- |
| 33건 | 1,023 | $0.81 | $0.16 | $0 / $0 | $0.97 | $26 |
| 80건 | 2,480 | $51.80 | $10.36 | $0 / $0 | $62.16 | $88 |
| 300건 | 9,300 | $290.50 | $58.10 | $0 / $43.00 | $391.60 | $417 |

- 계산은 (월 건수 − 무료 건수) × 단가예요. 예: 80건 Text Search는 (2,480 − 1,000) × $0.035 = $51.80예요.
- 300건 Routes 코드 기준: Pro 3,100건(< 5,000) + Essentials 6,200건(< 1만)이라 $0이에요.
- 무료 한도는 SKU별로 결제 계정 단위예요. 같은 결제 계정의 다른 프로젝트가 Maps를 쓰면 무료분이 줄어요.
- FE 지도 로드(Dynamic Maps)는 상한이 없어요. 월 1만 건 무료, 그 뒤 1,000건당 $7예요.
- 추천: Text Search·Photos는 33건, Routes는 300건이에요. 이러면 Maps 최대 과금이 $0.97이라 예산은 $26이에요. 링크 분석이 많은 시연 기간에만 Text Search를 80건으로 올려요.

## 전체 되돌리기 순서

만든 순서의 반대로 지워요. 지우기 전에 백업 버킷에서 마지막 백업을 내려받아 두세요.

1. Vercel 환경 변수를 이전 값으로 되돌리고 다시 배포 (0-3)
2. GitHub 변수 삭제, 특히 `VM_DEPLOY_ENABLED` (17)
3. 알림 정책·업타임 체크·알림 채널 삭제 (19)
4. 스냅샷 일정 떼고 삭제, 남은 스냅샷 삭제 (16)
5. 배포 계정의 VM 권한과 사용자 지정 역할 삭제 (15)
6. VM 삭제 (14) — MySQL 데이터가 사라져요
7. 고정 IP 해제 (6) — VM을 지운 뒤 바로 해요. 붙지 않은 IP는 시간당 $0.015(월 $10.95)예요
8. WIF 공급자·풀 삭제 (13)
9. API 키 세 개 삭제 (11)
10. Secret 8개 삭제 (10, 11, 12)
11. 버킷 두 개 비우고 삭제, `wayviBackupWriter` 역할 삭제 (9) — 카드 사진과 백업이 사라져요
12. Artifact Registry 저장소 삭제 (8)
13. 서비스 계정 두 개 삭제 (7)
14. 방화벽·서브넷·네트워크 삭제 (5)
15. Maps 할당량 기본값으로 (4), 예산 삭제 (3), API 끄기 (2)
16. 프로젝트를 통째로 지울 때는 `gcloud projects delete "$PROJECT_ID"`예요. 30일 안에는 `gcloud projects undelete`로 살릴 수 있고, 그동안 리소스는 멈춰요.
