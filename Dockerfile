FROM maven:3.9.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY pom.xml .
COPY platform-core/pom.xml platform-core/
COPY audit-management/pom.xml audit-management/
COPY identity-access/pom.xml identity-access/
COPY tenant-management/pom.xml tenant-management/
COPY organization/pom.xml organization/
COPY product-information/pom.xml product-information/
COPY customer-management/pom.xml customer-management/
COPY supplier-management/pom.xml supplier-management/
COPY warehouse-management/pom.xml warehouse-management/
COPY inventory-management/pom.xml inventory-management/
COPY order-management/pom.xml order-management/
COPY logistics-management/pom.xml logistics-management/
COPY procurement/pom.xml procurement/
COPY returns-management/pom.xml returns-management/
COPY billing-reconciliation/pom.xml billing-reconciliation/
COPY analytics-reporting/pom.xml analytics-reporting/
COPY workflow-engine/pom.xml workflow-engine/
COPY integration-hub/pom.xml integration-hub/
COPY platform-app/pom.xml platform-app/
COPY . .
RUN mvn -pl platform-app -am clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
RUN addgroup -S nexus && adduser -S nexus -G nexus
COPY --from=builder /build/platform-app/target/platform-app-*.jar app.jar
USER nexus
EXPOSE 8080
ENTRYPOINT ["java", "-XX:+UseZGC", "-jar", "app.jar"]
