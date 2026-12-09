# Build Instructions

GeoServer ACL uses Maven for dependency management and Make for standardized build workflows.

## Tools Required
*   JDK 17+
*   Maven 3.9+
*   Docker (for integration tests and container builds)

## Quick Start (Makefile)

The project includes a `Makefile` to simplify common operations.

| Command | Description |
| :--- | :--- |
| `make install` | Full build (clean, install, test). |
| `make build-image` | Builds the ACL Service Docker image. |
| `make test` | Runs unit and integration tests. |
| `make format` | Applies code formatting (Palantir Java Format). |
| `make package` | Builds the modules without running the tests. |

## Maven Commands

If you prefer using Maven directly or need to pass specific flags:

### Full Build
```bash
./mvnw clean install
```

### Skip Tests
```bash
./mvnw clean install -DskipTests
```

### Build Docker Image
```bash
make package build-image
```

The image is tagged `geoservercloud/geoserver-acl:<version>`, with the version of the checkout.

## Release Process

The [Release Guide](release_guide.md) describes how to publish a release.
