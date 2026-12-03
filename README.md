# RemoteSign

RemoteSign is a Gradle plugin that sends JARs and Maven publication artifacts to a remote signing service. It requires Java 25 or newer.

## Set up the plugin

```groovy
plugins {
    id 'java'
    id 'maven-publish'
    id 'me.modmuss50.remotesign' version '0.5.0'
}

group = 'com.example'
version = '1.0.0'

publishing {
    publications {
        mavenJava(MavenPublication) {
            from components.java
        }
    }
    repositories {
        maven {
            url = layout.buildDirectory.dir('repo')
        }
    }
}

remoteSign {
    requestUrl = providers.environmentVariable("SIGNING_SERVER")
    pgpAuthKey = providers.environmentVariable("SIGNING_PGP_KEY")
    jarAuthKey = providers.environmentVariable("SIGNING_JAR_KEY")
    useDummyForTesting = !providers.environmentVariable("SIGNING_SERVER").present
    sign jar
    sign publishing.publications.mavenJava
}
```

## GitHub Actions

```yaml
name: Sign
on: workflow_dispatch

jobs:
  sign:
    runs-on: ubuntu-24.04
    permissions:
      contents: read
      id-token: write
    steps:
      - uses: actions/checkout@v7.0.1
      - uses: actions/setup-java@v6.3.0
        with:
          distribution: temurin
          java-version: '25'
      - run: ./gradlew signJar publish
        env:
          SIGNING_SERVER: ${{ secrets.SIGNING_SERVER }}
          SIGNING_PGP_KEY: ${{ secrets.SIGNING_PGP_KEY }}
          SIGNING_JAR_KEY: ${{ secrets.SIGNING_JAR_KEY }}
```

By default, RemoteSign requests a JWT with the audience `signd`. It sends the token in the `Authorization: Bearer <jwt>` header alongside the multipart signing request. A missing OIDC environment variable or a failed token request stops signing before the artifact is sent.

Set `useGitHubOidc = false` in the `remoteSign` block to sign using only the configured signing key.
