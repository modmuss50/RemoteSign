package me.modmuss50.remotesign.test

import io.javalin.Javalin
import io.javalin.http.Handler
import org.gradle.testkit.runner.GradleRunner
import spock.lang.Specification
import spock.lang.TempDir

import java.util.concurrent.atomic.AtomicInteger

import static org.gradle.testkit.runner.TaskOutcome.SUCCESS

class RemoteSignIntegrationSpec extends Specification {
    private static final String OIDC_TOKEN = "opaque-test-token"
    private static final Handler ISSUE_TOKEN = { context ->
        assert context.header("Authorization") == "Bearer runner-credential"
        assert context.queryParam("api-version") == "2.0"
        assert context.queryParam("audience") == "signd"
        context.contentType("application/json").result("""{"count":1,"value":"${OIDC_TOKEN}"}""")
    }

    @TempDir
    File testProjectDir
    File buildFile

    private Javalin javalin

    def setup() {
        buildFile = new File(testProjectDir, "build.gradle")
        buildFile << """
            plugins {
                id 'java'
                id 'me.modmuss50.remotesign'
                id 'maven-publish'
            }
        """
    }

    private void startSigningServer(Handler handler, Handler oidcHandler = ISSUE_TOKEN) {
        javalin = Javalin.create { config ->
            config.routes.post("/sign", handler)
            config.routes.get("/oidc", oidcHandler)
        }.start("127.0.0.1", 0)

        buildFile << """
            remoteSign {
                requestUrl = "http://127.0.0.1:${javalin.port()}/sign"
                pgpAuthKey = "pgp"
                jarAuthKey = "jar"
            }
        """
    }

    private GradleRunner signingBuild(String... arguments) {
        def environment = new HashMap<>(System.getenv())
        environment.remove("ACTIONS_ID_TOKEN_REQUEST_URL")
        environment.remove("ACTIONS_ID_TOKEN_REQUEST_TOKEN")
        return GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withArguments(arguments)
                .withPluginClasspath()
                .withEnvironment(environment)
    }

    private GradleRunner withOidc(GradleRunner runner, String endpoint = "/oidc?api-version=2.0") {
        def environment = new HashMap<>(runner.environment)
        String url = "http://127.0.0.1:${javalin.port()}${endpoint}"
        environment.put("ACTIONS_ID_TOKEN_REQUEST_URL", url)
        environment.put("ACTIONS_ID_TOKEN_REQUEST_TOKEN", "runner-credential")
        return runner.withEnvironment(environment)
    }

    def cleanup() {
        javalin?.stop()
    }

    def signJar() {
        buildFile << """
            jar {
                archiveFileName = "signing test.jar"
            }
            remoteSign {
                sign jar
            }
        """

        given:
        def requests = new AtomicInteger()
        def inputJar = new File(testProjectDir, "build/libs/signing test.jar")
        startSigningServer {
            assert it.header("Authorization") == "Bearer ${OIDC_TOKEN}"
            assert it.formParam("op") == "JARSIGN"
            assert it.formParam("key") == "jar"
            def upload = it.uploadedFile("file")
            assert upload.filename() == inputJar.name
            byte[] uploadedBytes = upload.content().withCloseable { stream -> stream.readAllBytes() }
            assert Arrays.equals(uploadedBytes, inputJar.bytes)

            if (requests.incrementAndGet() == 1) {
                it.status(500)
            } else {
                it.result("Success")
            }
        }
        when:
            def result = withOidc(signingBuild('build', 'signJar', '--stacktrace')).build()
        then:
            result.task(":build").outcome == SUCCESS
            result.task(":signJar").outcome == SUCCESS
            requests.get() == 2
            new File(testProjectDir, "build/remotesign/signJar/signing test.jar").text == "Success"
    }

    def "does not sign without GitHub OIDC environment variables"() {
        given:
        buildFile << "remoteSign { sign jar }\n"
        def signingRequests = new AtomicInteger()
        startSigningServer { context ->
            signingRequests.incrementAndGet()
            context.result("Unexpected signing request")
        }

        when:
        def result = signingBuild('signJar').buildAndFail()

        then:
        result.output.contains("GitHub Actions OIDC requires both ACTIONS_ID_TOKEN_REQUEST_URL and ACTIONS_ID_TOKEN_REQUEST_TOKEN")
        signingRequests.get() == 0
    }

    def "signs with only the signing key when GitHub OIDC is disabled"() {
        given:
        buildFile << """
            remoteSign {
                useGitHubOidc = false
                sign jar
            }
        """
        def tokenRequests = new AtomicInteger()
        def signingRequests = new AtomicInteger()
        startSigningServer({ context ->
            assert context.header("Authorization") == null
            assert context.formParam("key") == "jar"
            signingRequests.incrementAndGet()
            context.result("Success")
        }, { context ->
            tokenRequests.incrementAndGet()
            context.status(500)
        })
        def runner = signingBuild('signJar', '--configuration-cache')
        if (oidcAvailable) {
            withOidc(runner)
        }

        when:
        def result = runner.build()

        then:
        result.task(":signJar").outcome == SUCCESS
        tokenRequests.get() == 0
        signingRequests.get() == 1

        where:
        oidcAvailable << [false, true]
    }

    def "does not sign when GitHub OIDC token acquisition fails"() {
        given:
        buildFile << "remoteSign { sign jar }\n"
        def signingRequests = new AtomicInteger()
        startSigningServer({ context ->
            signingRequests.incrementAndGet()
            context.result("Unexpected signing request")
        }, { context ->
            assert context.queryParam("audience") == "signd"
            context.status(status).result(body)
        })

        when:
        def result = withOidc(signingBuild('signJar'), "/oidc").buildAndFail()

        then:
        result.output.contains(message)
        signingRequests.get() == 0

        where:
        status | body                      | message
        403    | '{"message":"Forbidden"}' | "GitHub Actions OIDC token request returned HTTP 403"
        200    | '{"value":"  "}'          | "GitHub Actions OIDC response did not contain a non-blank token"
        200    | '{"value":123}'           | "GitHub Actions OIDC response did not contain a non-blank token"
        200    | '{}'                      | "GitHub Actions OIDC response did not contain a non-blank token"
        200    | 'invalid response'        | "GitHub Actions OIDC response was not valid JSON"
    }

    def "publication signing shares one OIDC token per build"() {
        buildFile << """
            publishing {
                publications {
                    maven(MavenPublication) {
                        groupId = 'org.gradle.sample'
                        artifactId = 'library'
                        version = '1.1'
            
                        from components.java
                    }
                }
                repositories {
                    maven {
                        url = layout.buildDirectory.dir('repo')
                    }
                }
            }
        """

        buildFile << """
            remoteSign {
                sign publishing.publications.maven
            }
        """

        given:
        def tokenRequests = new AtomicInteger()
        def signingRequests = new AtomicInteger()
        startSigningServer({ context ->
            assert context.header("Authorization") == "Bearer ${OIDC_TOKEN}"
            assert context.formParam("op") == "PGPSIGN"
            assert context.formParam("key") == "pgp"
            assert context.uploadedFile("file").size() > 0
            signingRequests.incrementAndGet()
            context.result("Success")
        }, { context ->
            tokenRequests.incrementAndGet()
            ISSUE_TOKEN.handle(context)
        })
        def runner = withOidc(signingBuild('build', 'publish', '--stacktrace', '--parallel', '--configuration-cache', '--rerun-tasks'))

        when:
        def result = runner.build()

        then:
        result.task(":publish").outcome == SUCCESS
        signingRequests.get() > 1
        tokenRequests.get() == 1
        new File(testProjectDir, "build/repo/org/gradle/sample/library/1.1/library-1.1.jar.asc").text == "Success"

        when:
        int firstBuildSignatures = signingRequests.get()
        def nextBuild = runner.build()

        then:
        nextBuild.task(":publish").outcome == SUCCESS
        nextBuild.output.contains("Reusing configuration cache.")
        signingRequests.get() == 2 * firstBuildSignatures
        tokenRequests.get() == 2
    }

    def "dummy signing does not require an OIDC token"() {
        given:
        buildFile << """
            jar {
                archiveFileName = "dummy.jar"
            }
            remoteSign {
                useDummyForTesting = true
                sign jar
            }
        """

        when:
        def result = signingBuild('signJar').build()

        then:
        result.task(":signJar").outcome == SUCCESS
        Arrays.equals(new File(testProjectDir, "build/libs/dummy.jar").bytes,
                new File(testProjectDir, "build/remotesign/signJar/dummy.jar").bytes)
    }
}
