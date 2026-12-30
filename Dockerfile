# Builds Triq and runs it as a public server. It needs DATABASE_URL, see README.md.
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre
RUN apt-get update && apt-get install -y --no-install-recommends libstdc++6 && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /build/target/dependency ./lib
COPY --from=build /build/target/classes ./classes
# To use YOLO online: put best.onnx in models/, remove "models/" from .gitignore, add "!models" to .dockerignore and add
# COPY models ./models
RUN useradd --system --create-home triq
USER triq
# The last setting refuses pictures with a huge number of pixels, they would fill the memory
ENV TRIQ_ONLINE=1 OPENCV_IO_MAX_IMAGE_PIXELS=40000000
CMD ["java", "-XX:MaxRAMPercentage=50", "-Djava.awt.headless=true", "-Dsun.net.httpserver.maxReqTime=60", "-cp", "classes:lib/*", "ma.emsi.triq.Main"]
