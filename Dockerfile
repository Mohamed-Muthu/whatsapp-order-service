# Builds the order-service into a small Docker image.
#
# It has two stages:
#   1. "build": a full JDK with Maven compiles the code into a .jar file.
#   2. "run":   only a Java runtime (JRE) and that .jar. The compiler, Maven
#               and the source code are left behind, so the image is smaller
#               and has less inside that could be attacked.

# ---------- Stage 1: build ----------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

# Copy only the Maven files first and download the libraries.
# Docker caches each step: as long as pom.xml does not change, this slow
# download is reused and later builds take seconds instead of minutes.
COPY mvnw pom.xml ./
COPY .mvn .mvn
# Windows can add CRLF line endings and drop the "executable" flag from mvnw.
# These two commands fix both, so the build works from any computer.
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
RUN ./mvnw -B -q dependency:go-offline

# Now copy the source code and build the jar.
# Tests are skipped HERE because the database test needs Docker, which is not
# available inside a Docker build. Run "mvnw test" on your computer instead.
COPY src src
RUN ./mvnw -B -q package -DskipTests

# ---------- Stage 2: run ----------
FROM eclipse-temurin:21-jre
WORKDIR /app

# Run as a normal user, not root. If someone ever broke into the app,
# they could not take over the whole container.
RUN groupadd --system spring && useradd --system --gid spring spring
USER spring

COPY --from=build /app/target/order-service-0.0.1-SNAPSHOT.jar app.jar

# Documents that the app listens on port 8080 (compose.yaml publishes it).
EXPOSE 8080

# MaxRAMPercentage: let Java use up to 75% of the memory the container gets.
# Without it, Java may size itself for the whole machine and be killed.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
