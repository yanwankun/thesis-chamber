# ---- 构建阶段：Maven 3.9 + JDK 17 ----
FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /build

# Maven 镜像源配置（阿里云，国内服务器下载依赖更快）
COPY deploy/maven-settings.xml /root/.m2/settings.xml

# 先复制 pom，缓存依赖下载层；源码变动时不重复下载全部依赖
COPY pom.xml ./
COPY thesis-chamber-domain/pom.xml thesis-chamber-domain/
COPY thesis-chamber-dao/pom.xml thesis-chamber-dao/
COPY thesis-chamber-infra/pom.xml thesis-chamber-infra/
COPY thesis-chamber-app/pom.xml thesis-chamber-app/
COPY thesis-chamber-web/pom.xml thesis-chamber-web/
RUN mvn -B -q dependency:go-offline

# 复制源码并打包（测试在 CI / 本地跑，镜像构建跳过以加快部署）
COPY thesis-chamber-domain/src thesis-chamber-domain/src
COPY thesis-chamber-dao/src thesis-chamber-dao/src
COPY thesis-chamber-infra/src thesis-chamber-infra/src
COPY thesis-chamber-app/src thesis-chamber-app/src
COPY thesis-chamber-web/src thesis-chamber-web/src
RUN mvn -B -q -DskipTests package

# ---- 运行阶段：JRE 17 ----
FROM eclipse-temurin:17-jre-jammy

# curl 供容器健康检查使用
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY --from=build /build/thesis-chamber-web/target/thesis-chamber-web-*.jar app.jar

ENV TZ=Asia/Shanghai \
    JAVA_OPTS=""

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
