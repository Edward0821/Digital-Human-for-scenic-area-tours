# es-demo-es:8.15.0 现场重建（原 Dockerfile.es 在课程分享目录，本机缺失）
# 口径与 docker-compose.search.yml 头注释一致：ES 8.15.0 + analysis-ik 8.15.0（版本严格一致）
# IK 走 INFINI 国内 CDN；基础镜像走 DaoCloud 源（docker.io 直连被墙）
FROM docker.m.daocloud.io/library/elasticsearch:8.15.0
RUN bin/elasticsearch-plugin install --batch https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-8.15.0.zip
