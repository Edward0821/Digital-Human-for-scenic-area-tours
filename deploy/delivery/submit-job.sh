#!/usr/bin/env bash
# Flink 画像作业提交（供 Windows 端 start-all.ps1 经 docker cp + bash 调用）
# 为什么单独成脚本：PowerShell 5.1 会丢弃 "" 空字符串实参、且整段含引号字符串
# 经 docker exec 传递时引号配对会被打乱（PS 7.3 才修复）——把引号留给容器内 bash
# 处理最可靠。--redis-password "" 是踩坑清单 #3：源码默认密码非空，不传空值必 AUTH 炸。
set -e
flink run -d -c com.scenic.flinkjob.TrackProfileJob \
  /opt/job-jar/flink-profile-job.jar \
  --bootstrap scenic-kafka:29092 \
  --redis-host scenic-redis \
  --redis-password "" \
  --topic scenic-track
