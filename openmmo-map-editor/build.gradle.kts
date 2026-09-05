plugins {
  kotlin("jvm") version "2.3.20"
  application
}

repositories {
  mavenCentral()
}

dependencies {
  implementation("com.google.code.gson:gson:2.13.2")
  implementation("org.jogamp.jogl:jogl-all:2.6.0")
  implementation("org.jogamp.jogl:jogl-all:2.6.0:natives-windows-amd64")
  implementation("org.jogamp.gluegen:gluegen-rt:2.6.0")
  implementation("org.jogamp.gluegen:gluegen-rt:2.6.0:natives-windows-amd64")
  testImplementation(kotlin("test"))
}

kotlin {
  jvmToolchain(17)
}

application {
  mainClass.set("de.lananahwp.openmmo.mapeditor.MainKt")
  applicationDefaultJvmArgs =
      listOf(
          "--add-exports=java.base/java.lang=ALL-UNNAMED",
          "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
          "--add-exports=java.desktop/sun.java2d=ALL-UNNAMED",
          "--add-opens=java.desktop/sun.awt=ALL-UNNAMED",
          "--add-opens=java.desktop/sun.java2d=ALL-UNNAMED",
      )
}

tasks.jar {
  manifest { attributes["Main-Class"] = "de.lananahwp.openmmo.mapeditor.MainKt" }
  duplicatesStrategy = DuplicatesStrategy.EXCLUDE
  from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
}

tasks.register<JavaExec>("smokeTest") {
  dependsOn(tasks.classes)
  classpath = sourceSets.main.get().runtimeClasspath
  mainClass.set("de.lananahwp.openmmo.mapeditor.SmokeTestKt")
}

tasks.register<JavaExec>("glTest") {
    dependsOn(tasks.classes)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("de.lananahwp.openmmo.mapeditor.GlTestKt")

    jvmArgs(
        "--add-exports=java.base/java.lang=ALL-UNNAMED",
        "--add-exports=java.desktop/sun.awt=ALL-UNNAMED",
        "--add-exports=java.desktop/sun.java2d=ALL-UNNAMED",
        "--add-opens=java.desktop/sun.awt=ALL-UNNAMED",
        "--add-opens=java.desktop/sun.java2d=ALL-UNNAMED"
    )
}

tasks.register<JavaExec>("seamDiagnostic") {
  dependsOn(tasks.classes)
  classpath = sourceSets.main.get().runtimeClasspath
  mainClass.set("de.lananahwp.openmmo.mapeditor.NdsSeamDiagnosticKt")
  args(projectDir.parentFile.absolutePath)
}

tasks.register<JavaExec>("textureDiagnostic") {
  dependsOn(tasks.classes)
  classpath = sourceSets.main.get().runtimeClasspath
  mainClass.set("de.lananahwp.openmmo.mapeditor.NdsTextureDiagnosticKt")
  args(projectDir.parentFile.absolutePath)
}

tasks.register<JavaExec>("ndsEditingDiagnostic") {
  dependsOn(tasks.classes)
  classpath = sourceSets.main.get().runtimeClasspath
  mainClass.set("de.lananahwp.openmmo.mapeditor.NdsEditingDiagnosticKt")
  args(projectDir.parentFile.absolutePath)
}

tasks.register<JavaExec>("propCatalogSheets") {
  dependsOn(tasks.classes)
  classpath = sourceSets.main.get().runtimeClasspath
  mainClass.set("de.lananahwp.openmmo.mapeditor.NdsPropCatalogGeneratorKt")
  args(projectDir.parentFile.absolutePath, layout.buildDirectory.dir("prop-catalog").get().asFile.absolutePath)
}
tasks.register<JavaExec>("bdhcDiagnostic") {
  dependsOn(tasks.classes)
  classpath = sourceSets.main.get().runtimeClasspath
  mainClass.set("de.lananahwp.openmmo.mapeditor.NdsBdhcDiagnosticKt")
  args(
      providers.gradleProperty("rom").getOrElse(""),
      providers.gradleProperty("family").getOrElse("pt"),
  )
}
