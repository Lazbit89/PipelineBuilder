plugins { application }

application { mainClass = "org.lazberry.rehearsal.app.App" }

dependencies {
    // Not called from here: the app copies these jars to the server.
    runtimeOnly(project(":engine"))
    runtimeOnly(project(":helper"))
    runtimeOnly(project(":tools"))
    implementation("com.google.code.gson:gson:2.13.2")
    implementation("org.yaml:snakeyaml:2.5")
    testImplementation(platform("org.junit:junit-bom:5.13.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks {
    // New projects get the same Gradle wrapper as this one.
    processResources {
        from(rootDir) { include("gradlew", "gradlew.bat"); into("wrapper") }
        from(rootDir.resolve("gradle/wrapper")) { into("wrapper") }
    }

    test { useJUnitPlatform() }

    // A folder with an .exe and its own Java, so nothing else has to be installed.
    register<Exec>("exe") {
        val install = named<Sync>("installDist")
        dependsOn(install)
        val out = layout.buildDirectory.dir("exe")
        val jdk = project.javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(21) }
        doFirst {
            delete(out)
            commandLine(jdk.get().metadata.installationPath.file("bin/jpackage").asFile.path, "--type", "app-image", "--name", "PipelineBuilder", "--icon", file("icon.ico").path,
                "--input", install.get().destinationDir.resolve("lib").path, "--main-jar", "app.jar", "--main-class", application.mainClass.get(),
                "--add-modules", "java.base,java.compiler,java.desktop,java.net.http,java.sql,jdk.crypto.ec,jdk.httpserver", "--dest", out.get().asFile.path)
        }
    }
}
