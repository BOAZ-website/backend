#!/bin/bash
set -e

# 부팅 직후에는 네트워크나 인스턴스 자격 증명이 늦게 준비될 수 있어 조회를 재시도함
# 전체 재시도 시간은 systemd 시작 제한 시간(기본 90초)보다 짧아야 함
RETRY_DEADLINE_SECONDS=60
RETRY_INTERVAL_SECONDS=3
# 재시도는 아래 get_param에서 하므로 AWS CLI 자체 재시도는 끔
export AWS_MAX_ATTEMPTS=1

get_param() {
    local name=$1 value
    while true; do
        if value=$(aws ssm get-parameter \
            --name "$name" \
            --with-decryption \
            --region ap-northeast-2 \
            --query "Parameter.Value" \
            --output text \
            --cli-connect-timeout 5 \
            --cli-read-timeout 5); then
            printf '%s' "$value"
            return 0
        fi
        if [ "$SECONDS" -ge "$RETRY_DEADLINE_SECONDS" ]; then
            echo "파라미터 조회 실패, 재시도 종료: ${name}" >&2
            return 1
        fi
        echo "파라미터 조회 실패, ${RETRY_INTERVAL_SECONDS}초 후 재시도: ${name}" >&2
        sleep "$RETRY_INTERVAL_SECONDS"
    done
}

mkdir -p /run/boaz
> /run/boaz/app.env

PARAMS=(
    DB_URL
    DB_USERNAME
    DB_PASSWORD
    JWT_SECRET
    S3_RECRUITMENT_BUCKET_NAME
    S3_ARCHIVING_BUCKET_NAME
    KAKAO_CLIENT_ID
    KAKAO_CLIENT_SECRET
    GOOGLE_CLIENT_ID
    GOOGLE_CLIENT_SECRET
    NAVER_CLIENT_ID
    NAVER_CLIENT_SECRET
    SWAGGER_USER
    SWAGGER_PASSWORD
)

for param in "${PARAMS[@]}"; do
    value=$(get_param "$param")
    echo "${param}=${value}" >> /run/boaz/app.env
done

chown boaz:boaz /run/boaz/app.env
chmod 600 /run/boaz/app.env
