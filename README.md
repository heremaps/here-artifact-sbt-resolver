[![Build Status](https://github.com/heremaps/here-artifact-sbt-resolver/actions/workflows/release.yml/badge.svg)](https://github.com/heremaps/here-artifact-sbt-resolver/actions?query=workflow%3ARelease+branch%3Amaster)
[![Maven Central](https://img.shields.io/maven-central/v/com.here.platform.artifact/sbt-resolver.svg)](https://central.sonatype.com/artifact/com.here.platform.artifact/sbt-resolver)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

# HERE SBT Resolver for Workspace and Marketplace

## Introduction
The HERE platform SBT resolver plugin provides Java and Scala developers with access to HERE platform
artifacts via SBT. It uses your HERE platform credentials to generate tokens so that it can pull your
SBT project dependencies from the HERE platform.

This allows Marketplace and Workspace users to [fetch platform schemas](https://www.here.com/docs/bundle/here-workspace-developer-guide-java-scala/page/proto-schema/README.html).
In addition, the users can [fetch the Java / Scala Data Client Library](https://www.here.com/docs/bundle/data-client-library-developer-guide-java-scala/page/client/get-data.html)
which offers access to data in the HERE Data API.

Go to [the HERE Developer portal](https://developer.here.com/products/platform) to learn more about the HERE platform.

## Limitation
The SBT resolver plugin is provided 'as is' and not officially part of Workspace or Marketplace.
While there is no official support by HERE, you may still raise issues via GitHub. We may be able to help.

## Prerequisites
To access the libraries and schemas from the HERE platform, you need a HERE Workspace and/or a HERE Marketplace account.
If you don’t have an account yet, go to [Pricing and Plans](https://www.here.com/get-started/pricing) to apply for a free trial.

Once you have enabled your account you need to create the credentials and prepare your environment.
Workspace users can find corresponding guidance [in the documentation for Java and Scala developers](https://www.here.com/docs/bundle/here-workspace-developer-guide-java-scala/page/topics/how-to-use-sdk.html).
Marketplace users can find instructions in the [Marketplace Consumer user guide](https://www.here.com/docs/bundle/marketplace-consumer-user-guide/page/topics/link-catalogs.html#set-up-your-credentials).

Please note, by default the SBT Resolver plugin uses the `credentials.properties` file provided in the `.here` directory in the user home directory. 
Credentials are selected in this order:
- The first option is the system property `hereCredentialsFile`, the property should be added to the sbt command the following way `-DhereCredentialsFile=/full/path/to/credentials.properties`.
- The second option is the environment variable `HERE_CREDENTIALS_FILE`.  The variable should contain the full file path to the `credentials.properties` file to be used. The variable is taken into account only if there is no system property provided.
- The third option is `HERE_CREDENTIALS_STRING`, containing newline-separated `key=value` properties. It is used when neither file override is set.
- Otherwise, the plugin reads `~/.here/credentials.properties`.

Empty overrides are ignored. An explicitly selected file must exist and contain all required properties; credentials from different sources are not merged.

This version is compatible with:
- Scala 2.12 with SBT 1.x
- Scala 3 with SBT 2.x

For Scala 2.11 support, use [SBT Resolver 2.0.35](https://central.sonatype.com/artifact/com.here.platform.artifact/sbt-resolver/2.0.35)
or an earlier version released before the SBT 2.x migration.

### JWK authentication (`private_key_jwt`)

The resolver supports the same OAuth 2.1 `private_key_jwt` authentication as the
[HERE Maven Wagon plugin](https://github.com/heremaps/here-artifact-maven-wagon).
Register your RSA public key as a JWK with HERE Account, then configure the matching
private key in your credentials file or `HERE_CREDENTIALS_STRING`:

```properties
here.auth.method=private_key_jwt
here.token.endpoint.url=https://account.api.here.com/oauth2/token
here.client.id=YOUR_CLIENT_ID
here.private.key=/full/path/to/private-key.pem
here.key.id=YOUR_REGISTERED_KEY_ID
here.signing.algorithm=RS256
```

- `here.private.key` is a PKCS#8 RSA private key, supplied as a PEM file path, inline
  PEM content, or a single-line base64 key body. For inline multiline PEM content,
  escape newlines as `\n` in the properties value. A file path or single-line base64
  body is simplest for `HERE_CREDENTIALS_STRING`.
- `here.key.id` is optional and supplies the JWT header's `kid`.
- `here.signing.algorithm` is optional and defaults to `RS256`, the supported algorithm.
- `here.token.scope` and `here.user.id` remain optional.
- Access-key properties are not required when `here.auth.method=private_key_jwt`.

The resolver uses HERE's OAuth client to sign the client assertion and exchange it
for a bearer token. See HERE's [OAuth 2.1 setup guide](https://docs.here.com/identity-and-access-management/docs/how-to-authorize-with-oauth-21)
for public-key registration.

When `here.auth.method` is absent or has a different value, the existing access-key
authentication is used, requiring `here.client.id`, `here.access.key.id`,
`here.access.key.secret`, and `here.token.endpoint.url`.

## How to use it?
This SBT resolver plugin is published on [Maven Central](https://search.maven.org/artifact/com.here.platform.artifact/sbt-resolver)
so you can conveniently use it from your project.
The `sbt-resolver` plugin can be registered by adding an entry to the `project/plugins.sbt` file as follows:


    addSbtPlugin("com.here.platform.artifact" %% "sbt-resolver" % sbtResolverVersion)


If you're encountering issues or using earlier versions, you might have to explicitly declare the Maven Central repository:
```scala
resolvers += Resolver.url(
  "MAVEN_CENTRAL",
  url("https://repo.maven.apache.org/maven2"))(
  Patterns("[organisation]/[module]/[revision]/[artifact]-[revision](-[classifier]).[ext]", 
  "[organisation]/[module]/[revision]/[artifact]_[scalaVersion]_[sbtVersion]-[revision](-[classifier]).[ext]") )
```

For example, to fetch the HERE Map Content - Topology Geometry - Protocol Buffers schema and the related Java and Scala bindings set the following dependencies:


    resolvers += "HERE_PLATFORM_ARTIFACT" at "here+artifact-service://artifact-service"

    libraryDependencies += "com.here.schema.rib" % "topology-geometry_v2_proto" % topologyGeometryVersion
    libraryDependencies += "com.here.schema.rib" % "topology-geometry_v2_java" % topologyGeometryVersion
    libraryDependencies += "com.here.schema.rib" % "topology-geometry_v2_scala" % topologyGeometryVersion


As a Marketplace user you can add this dependency for fetching the Java / Scala Data Client Library:


    resolvers += "HERE_PLATFORM_ARTIFACT" at "here+artifact-service://artifact-service"

    libraryDependencies += "com.here.platform.data.client" %% "data-client" % dataClientVersion


`here+artifact-service://artifact-service` is a placeholder URL which will be replaced by the plugin dynamically based on your credentials.
The latest versions of the Data Client Library and Schemas can be found in [SDK documentation](https://www.here.com/docs/bundle/here-workspace-developer-guide-java-scala/page/sdk-libraries.html).

#### Proxy Setup
To enable SBT and the HERE SBT resolver plugin to work behind a proxy,
you need to use standard `http_proxy` and `https_proxy` environment variables, like:
```shell
sbt -Dhttp.proxyHost=PROXY_HOST -Dhttp.proxyPort=PROXY_PORT -Dhttp.proxyUser=PROXY_USERNAME -Dhttp.proxyPassword=PROXY_PASSWORD
```
Alternatively, pass those by setting `JAVA_OPTS` in the environment variable, like:
```shell
export JAVA_OPTS="-Dhttp.proxyHost=PROXY_HOST -Dhttp.proxyPort=PROXY_PORT -Dhttp.proxyUser=PROXY_USERNAME -Dhttp.proxyPassword=PROXY_PASSWORD"
```

## License
Copyright (C) 2019-2026 HERE Europe B.V.

Unless otherwise noted in `LICENSE` files for specific files or directories, the [LICENSE](LICENSE) in the root applies to all content in this repository.
