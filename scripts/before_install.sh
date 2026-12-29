#!/bin/bash
set -e

# 환경변수 조회를 재시도하는 중(activating)에도 멈추도록 실행 상태 대신 유닛이 설치됐는지로 판단함
if systemctl cat boaz.service >/dev/null 2>&1; then
    systemctl stop boaz.service
fi

id boaz >/dev/null 2>&1 || useradd --system --home /opt/boaz --shell /usr/sbin/nologin boaz

mkdir -p /opt/boaz/logs /opt/boaz/scripts /run/boaz /var/log/boaz
chown -R boaz:boaz /opt/boaz /run/boaz /var/log/boaz
