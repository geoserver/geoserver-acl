# Installation Guide

This guide details how to deploy GeoServer ACL.

## Deployment Options

1.  **Docker Compose (Recommended)**: The simplest way to run the ACL service alongside a database.
2.  **GeoServer Cloud**: ACL support is built-in; no separate installation required.
3.  **Manual Installation**: Run the JAR file directly on your infrastructure.

---

## Method 1: Docker Compose (Recommended)

You do not need to build the application. We provide official Docker images.

### 1. Create a Compose File
Create a file named `docker-compose.yml` with the following content:

```yaml
volumes:
  acl_data:

services:
  acldb:
    image: imresamu/postgis:15-3.4
    environment:
      - POSTGRES_DB=acl
      - POSTGRES_USER=acl
      - POSTGRES_PASSWORD=acls3cr3t
    volumes:
      - acl_data:/var/lib/postgresql/data
    restart: always
    ports:
      - 6432:5432
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U acl"]
      interval: 5s
      timeout: 5s
      retries: 5
    deploy:
      resources:
        limits:
          cpus: '4.0'
          memory: 2G

  acl:
    image: geoservercloud/geoserver-acl:latest
    environment:
      - PG_HOST=acldb
      - PG_PORT=5432
      - PG_DB=acl
      - PG_SCHEMA=acl
      - PG_USERNAME=acl
      - PG_PASSWORD=acls3cr3t
    ports:
      - 8080:8080
    depends_on:
      acldb:
        condition: service_healthy
        required: true
```

### 2. Start the Services
Run the following command in the directory where you created the file:

```bash
docker compose up -d
```

### 3. Connect GeoServer
Once the ACL service is running (accessible at `http://localhost:8080/acl`), configure your GeoServer instance to use it via the ACL Plugin.

---

## Method 2: GeoServer Cloud

If you are using [GeoServer Cloud](https://geoserver.org/geoserver-cloud/), ACL support is integrated out-of-the-box.

To enable it, simply activate the `acl` Spring Boot profile for your services. No additional plugin installation is required.

Refer to the [GeoServer Cloud Documentation](https://geoserver.org/geoserver-cloud/) for detailed configuration instructions.

---

## Method 3: Manual Installation

If you cannot use Docker, you can build the service and run its JAR file.

### Prerequisites
*   **Java**: JDK 17 or higher.
*   **Database**: PostgreSQL 15+ with PostGIS extension.

### 1. Prepare the Database
Create a PostgreSQL database and enable PostGIS:

```sql
CREATE USER acl WITH PASSWORD 'acl_password';
CREATE DATABASE acldb OWNER acl;
\c acldb
CREATE EXTENSION postgis;
```

### 2. Build the Service
The releases publish the Docker image, not the JAR file of the service. Build the JAR file from the tag of the release:

```bash
git clone https://github.com/geoserver/geoserver-acl.git
cd geoserver-acl
git checkout <version>
make package
```

The build writes the service to `src/infrastructure/app-main/target/gs-acl-app-<version>-bin.jar`.

### 3. Run the ACL Service
Write the database connection to a file, for example `acl.yml`. [Configuration](configuration.md#database-connection) lists these settings and the other ones.

```yaml
pg:
  host: localhost
  port: 5432
  db: acldb
  schema: acl
  username: acl
  password: acl_password
```

Run the service with that file added to its configuration:

```bash
java -jar gs-acl-app-<version>-bin.jar --spring.config.additional-location=file:./acl.yml
```

The service creates the `acl` schema and its tables at startup, and answers at `http://localhost:8080/acl`.

### 4. Install the GeoServer Plugin
The GeoServer plugin is the `acl` community module of GeoServer, described in the [GeoServer user manual](https://docs.geoserver.org/latest/en/user/community/acl/).

1.  Download `geoserver-<version>-acl-plugin.zip` for your GeoServer version from the community modules of the [GeoServer nightly builds](https://build.geoserver.org/geoserver/).
2.  Stop GeoServer, and unzip the plugin into `WEB-INF/lib`.
3.  Give GeoServer the URL of the ACL API and the credentials of the `geoserver` user, for example with the Java system properties `-Dgeoserver.acl.client.basePath=http://localhost:8080/acl/api`, `-Dgeoserver.acl.client.username=geoserver` and `-Dgeoserver.acl.client.password=s3cr3t`. [GeoServer Plugin Configuration](configuration.md#geoserver-plugin-configuration) lists the settings.
4.  Start GeoServer. The **ACL Authorization** page of the web interface shows the URL of the service and tests the connection.

---

## Production Considerations

For a production environment, ensure you address the following:

*   **Security**: Change the default passwords: the password of the database user, and the passwords of the `admin` and `geoserver` users of the service ([Configuration](configuration.md#configured-users)). Use a dedicated secret management system.
*   **High Availability**: Run multiple instances of the ACL service behind a load balancer.
*   **Database**: Use a managed PostgreSQL service (e.g., AWS RDS, Azure Database) with automated backups.
*   **Network**: Restrict access to the ACL service API (port 8080) and to its management port (8081) to trusted networks and the GeoServer instances.
