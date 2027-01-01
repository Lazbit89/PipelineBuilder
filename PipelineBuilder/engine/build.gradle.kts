evaluationDependsOn(":guard")

plugins { application }

application {
    applicationName = "rehearse"
    mainClass = "org.lazberry.rehearsal.engine.Main"
}

repositories { maven("https://repo.papermc.io/repository/maven-public/") }

dependencies {
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("org.yaml:snakeyaml:2.5")
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testCompileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
}

val javaHomes = listOf(21, 25).map { version ->
    javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(version) }
        .map { it.metadata.installationPath.asFile.path }
}

tasks {
    // The two jars that go into the clone travel inside the engine.
    processResources {
        from(project(":guard").tasks.named("shadowJar"), project(":probe").tasks.named("jar"))
    }

    test {
        useJUnitPlatform()
        include("**/*Test.class") // the fixture plugin needs a server to load
        // A Paper server folder to rehearse on; without it those tests are skipped.
        val server = providers.gradleProperty("server").orNull
        inputs.property("server", server ?: "")
        doFirst {
            systemProperty("java.homes", javaHomes.joinToString(File.pathSeparator) { it.get() })
            if (server != null) systemProperty("server", server)
        }
        testLogging.showStandardStreams = true
    }
}
