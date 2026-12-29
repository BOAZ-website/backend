#!/bin/bash
set -e

# 부팅 직후에는 네트워크나 인스턴스 자격 증명이 늦게 준비될 수 있어 조회를 재시도함
# 조회 전체를 이 시간 안에 끝냄. boaz.service의 TimeoutStartSec보다 짧아야 함(평소 14개 조회에 약 12초)
DEADLINE_SECONDS=60
RETRY_INTERVAL_SECONDS=3

ENV_FILE=/run/boaz/app.env

mkdir -p /run/boaz

# 비밀값이 든 파일을 처음부터 소유자만 읽게 만들고, 14개를 모두 받은 뒤에만 app.env로 바꿈
umask 077
TMP_FILE=$(mktemp "${ENV_FILE}.XXXXXX")
ERR_FILE=$(mktemp "${ENV_FILE}.err.XXXXXX")
trap 'rm -f "$TMP_FILE" "$ERR_FILE"' EXIT

# SSM_FETCH_FAILED는 실패 로그를 찾는 고정 문구. systemd journal로 나가므로 지표 필터를 쓰려면 CloudWatch 수집 설정이 따로 필요함
# 값은 로그에 남기지 않음
get_param() {
    local name=$1 value remaining
    while true; do
        remaining=$((DEADLINE_SECONDS - SECONDS))
        if [ "$remaining" -le 0 ]; then
            echo "SSM_FETCH_FAILED 제한 시간 초과: ${name}" >&2
            return 1
        fi
        if value=$(timeout -k 2 "$remaining" aws ssm get-parameter \
            --name "$name" \
            --with-decryption \
            --region ap-northeast-2 \
            --query "Parameter.Value" \
            --output text \
            --cli-connect-timeout 5 \
            --cli-read-timeout 5 2>"$ERR_FILE"); then
            printf '%s' "$value"
            return 0
        fi
        cat "$ERR_FILE" >&2
        # 이름 오타나 권한 누락은 다시 시도해도 풀리지 않으므로 바로 끝냄
        if grep -qE 'ParameterNotFound|AccessDenied' "$ERR_FILE"; then
            echo "SSM_FETCH_FAILED 이름 또는 권한 오류: ${name}" >&2
            return 1
        fi
        echo "파라미터 조회 실패, ${RETRY_INTERVAL_SECONDS}초 후 재시도: ${name}" >&2
        sleep "$RETRY_INTERVAL_SECONDS"
    done
}

PARAMS=(
    DB_URL
    DB_USERNAME
    DB_PASSWORD
    JWT_SECRET
    S3_RECRUITMENT_BUCKET_NAME
    S3_ARCHIVING_BUCKET_NAME
    S3_ATTENDANCE_BUCKET_NAME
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
    echo "${param}=${value}" >> "$TMP_FILE"
done

chown boaz:boaz "$TMP_FILE"
chmod 600 "$TMP_FILE"
mv -f "$TMP_FILE" "$ENV_FILE"
