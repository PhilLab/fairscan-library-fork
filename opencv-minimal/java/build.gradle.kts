plugins {
    id("java-library")
    alias(libs.plugins.jetbrains.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}
// Resolved outside dependencies {}, where project() would mean a project dependency.
val prepareOpenCV = project(":opencv-minimal").tasks.named("prepareOpenCV")

// opencv-classes.jar is produced by the parent project's prepareOpenCV task (it is also
// extracted from the official AAR). It is unpacked into this module's main output, so the
// classes are on the compile classpath of consumers (java-library exposes the classes
// directory, not the jar) and are packaged into this module's own jar. A local file
// dependency would not work: it is missing from a published POM.
val opencvClassesDir = layout.buildDirectory.dir("opencv-classes")
val unpackOpenCVClasses = tasks.register<Copy>("unpackOpenCVClasses") {
    dependsOn(prepareOpenCV)
    from(zipTree(layout.projectDirectory.file("../libs/opencv-classes.jar"))) {
        exclude("META-INF/MANIFEST.MF")
    }
    into(opencvClassesDir)
}
// Registered as a classes directory (not just an output dir) so that it is part of the
// "classes" variant consumers compile against.
(sourceSets.main.get().output.classesDirs as ConfigurableFileCollection).from(opencvClassesDir).builtBy(unpackOpenCVClasses)

// The IDE does not pick up the extra classesDirs above as a library root, which leaves org.opencv
// unresolved in the editor. During an IDE sync only, expose the jar as a regular file dependency.
// It is kept out of real builds, where it would put the classes on the classpath twice.
if (System.getProperty("idea.sync.active") == "true") {
    dependencies {
        api(files(layout.projectDirectory.file("../libs/opencv-classes.jar")).builtBy(prepareOpenCV))
    }
}
