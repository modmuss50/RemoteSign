package me.modmuss50.remotesign.test

import io.javalin.Javalin
import io.javalin.http.Handler
import org.gradle.testkit.runner.GradleRunner
import spock.lang.Specification
import spock.lang.TempDir

import java.util.concurrent.atomic.AtomicInteger

import static org.gradle.testkit.runner.TaskOutcome.SUCCESS

class RemoteSignIntegrationSpec extends Specification {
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

    private void startSigningServer(Handler handler) {
        javalin = Javalin.create { config ->
            config.routes.post("/sign", handler)
        }.start("127.0.0.1", 0)

        buildFile << """
            remoteSign {
                requestUrl = "http://127.0.0.1:${javalin.port()}/sign"
                pgpAuthKey = "pgp"
                jarAuthKey = "jar"
            }
        """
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
            def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withArguments('build', 'signJar', '--stacktrace')
                .withPluginClasspath()
                .build()
        then:
            result.task(":build").outcome == SUCCESS
            result.task(":signJar").outcome == SUCCESS
            requests.get() == 2
            new File(testProjectDir, "build/remotesign/signJar/signing test.jar").text == "Success"
    }

    def signPublication() {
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
        startSigningServer {
            assert it.formParam("op") == "PGPSIGN"
            assert it.formParam("key") == "pgp"
            assert it.uploadedFile("file").size() > 0
            it.result("Success")
        }
        when:
        def result = GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withArguments('build', 'publish', '--stacktrace', '--configuration-cache')
                .withPluginClasspath()
                .build()
        then:
        result.task(":publish").outcome == SUCCESS
        new File(testProjectDir, "build/repo/org/gradle/sample/library/1.1/library-1.1.jar.asc").text == "Success"
    }
}
