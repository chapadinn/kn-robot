plugins { kotlin("jvm") version "2.0.21"; application }
group = "dev.kn.robot"
version = "1.0.6"
repositories { mavenCentral() }
dependencies {
    implementation("net.dv8tion:JDA:5.6.1") { exclude(module = "opus-java") }
    implementation("com.mysql:mysql-connector-j:8.4.0")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.18.3")
    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("com.h2database:h2:2.3.232")
}
kotlin { jvmToolchain(17) }
application { mainClass.set("dev.kn.robot.MainKt") }
tasks.test { useJUnitPlatform() }
tasks.jar {
    manifest { attributes["Main-Class"] = "dev.kn.robot.MainKt" }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA", "module-info.class")
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
}


