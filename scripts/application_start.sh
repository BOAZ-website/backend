#!/bin/bash
set -e

systemctl enable boaz.service
# 앞서 시작 한도에 걸려 멈춘 상태여도 새 배포가 시작되게 함
systemctl reset-failed boaz.service || true
systemctl restart boaz.service
systemctl --no-pager status boaz.service
