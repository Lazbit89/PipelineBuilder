plugins {
    id("com.gradleup.shadow") version "9.2.2"
}

dependencies {
    implementation("net.bytebuddy:byte-buddy:1.18.11")
}

tasks {
    compileJava {
        // The hooks are inlined into these JDK classes, so they may name them.
        options.compilerArgs.addAll(listOf("--add-exports", "java.base/sun.nio.ch=ALL-UNNAMED"))
    }

    shadowJar {
        archiveFileName = "guard.jar"
        // Plugins may bring their own ByteBuddy; ours must not replace it.
        relocate("net.bytebuddy", "org.lazberry.rehearsal.guard.bytebuddy")
        manifest.attributes(
            "Premain-Class" to "org.lazberry.rehearsal.guard.GuardAgent",
            "Can-Retransform-Classes" to "true",
        )
    }
}
