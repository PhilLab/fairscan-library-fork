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
//
// The official jar has the bindings of all OpenCV modules, but libopencv_java4.so only contains
// openCVModulesToInclude (plus core). The Java classes of the other modules are left out, so that
// using them fails at compile time instead of with an UnsatisfiedLinkError at runtime.
val optionalModulePackages = listOf(
    "calib3d", "dnn", "features2d", "imgcodecs", "imgproc", "ml", "objdetect", "photo", "video", "videoio",
)
val includedModules = (findProperty("openCVModulesToInclude") as? String ?: "")
    .split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
val opencvClassesDir = layout.buildDirectory.dir("opencv-classes")
// The filtered classes again as a jar, for the IDE only (see below).
val opencvIdeJar = tasks.register<Jar>("opencvIdeJar") {
    destinationDirectory.set(layout.buildDirectory.dir("opencv-ide"))
    archiveFileName.set("opencv-classes.jar")
}
val unpackOpenCVClasses = tasks.register<Sync>("unpackOpenCVClasses") {
    dependsOn(prepareOpenCV)
    inputs.property("includedModules", includedModules)
    from(zipTree(layout.projectDirectory.file("../libs/opencv-classes.jar"))) {
        exclude("META-INF/MANIFEST.MF")
        exclude("org/opencv/osgi/**")
        (optionalModulePackages - includedModules).forEach { exclude("org/opencv/$it/**") }
    }
    into(opencvClassesDir)
    // Built along with every real build, so that it already exists when the IDE syncs
    // (a sync does not run tasks).
    finalizedBy(opencvIdeJar)
}
opencvIdeJar.configure { from(unpackOpenCVClasses) }
// Registered as a classes directory (not just an output dir) so that it is part of the
// "classes" variant consumers compile against.
(sourceSets.main.get().output.classesDirs as ConfigurableFileCollection).from(opencvClassesDir).builtBy(unpackOpenCVClasses)

// The IDE does not pick up the extra classesDirs above as a library root, which leaves org.opencv
// unresolved in the editor. During an IDE sync only, expose the filtered jar as a regular file
// dependency. It must be a jar: a directory file dependency is dropped from the Android Studio
// model. It is kept out of real builds, where it would put the classes on the classpath twice.
if (System.getProperty("idea.sync.active") == "true") {
    dependencies {
        api(files(opencvIdeJar))
    }
}
