"""Run queue and listening unit tests using a locally cached Kotlin compiler.

The Android Gradle tasks remain the full build and test entry point. This check
also works offline without the Android SDK, NDK or native audio libraries.
"""
import os
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
CACHE = Path(os.environ.get("ORCHARD_MAVEN_CACHE", str(Path.home() / ".gradle/caches/modules-2/files-2.1")))
OUT = ROOT / ".build-tools/verification"
OUT.mkdir(parents=True, exist_ok=True)


def jar(group, artifact, version=None):
    base = CACHE / group / artifact
    matches = [p for p in base.glob(f"{version or '*'}/*/*.jar") if not p.name.endswith(("-sources.jar", "-javadoc.jar"))]
    if not matches:
        raise SystemExit(f"Missing cached dependency: {group}:{artifact}")
    return sorted(matches, key=lambda p: tuple(int(n) if n.isdigit() else 0 for n in p.parts[-3].replace('-', '.').split('.')))[-1]


compiler = jar("org.jetbrains.kotlin", "kotlin-compiler-embeddable")
stdlib = jar("org.jetbrains.kotlin", "kotlin-stdlib", compiler.parts[-3])
compiler_cp = [compiler, stdlib, jar("org.jetbrains.kotlin", "kotlin-script-runtime"),
               jar("org.jetbrains.kotlin", "kotlin-reflect"), jar("org.jetbrains.kotlin", "kotlin-daemon-embeddable"),
               jar("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm"), jar("org.jetbrains", "annotations")]
trove = list((CACHE / "org.jetbrains.intellij.deps/trove4j").glob("*/*/*.jar"))
compiler_cp.extend(trove)
junit = jar("junit", "junit")
hamcrest = jar("org.hamcrest", "hamcrest-core")
test_cp = [stdlib, junit, hamcrest, jar("org.jetbrains", "annotations")]
src = ROOT / "mobile/android/app/src"
main = src / "main/java/dev/sfg/orchard/mobile"
tests = src / "test/java/dev/sfg/orchard/mobile"
sources = [main / "model/CatalogModels.kt", main / "playback/FisherYates.kt", main / "playback/QueueEditor.kt",
           main / "listening/ListeningAccumulator.kt", main / "listening/ListeningModels.kt", tests / "playback/QueueEditorTest.kt",
           tests / "playback/PlaylistBlendTest.kt", tests / "listening/ListeningAccumulatorTest.kt", tests / "listening/ListeningSessionTest.kt"]
java_home = os.environ.get("JAVA_HOME")
java = str(Path(java_home) / "bin/java.exe") if java_home else "java"
args = ["-no-stdlib", "-no-reflect", "-jvm-target", "17", "-classpath", os.pathsep.join(map(str, test_cp)), "-d", str(OUT / "tests.jar"), *map(str, sources)]
argfile = OUT / "compiler.args"
argfile.write_text("\n".join('"' + arg.replace('\\', '/').replace('"', '\\"') + '"' for arg in args), encoding="utf-8")
subprocess.run([java, "-cp", os.pathsep.join(map(str, compiler_cp)), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "@" + str(argfile)], check=True, cwd=ROOT)
subprocess.run([java, "-cp", os.pathsep.join(map(str, [OUT / "tests.jar", *test_cp])), "org.junit.runner.JUnitCore",
                "dev.sfg.orchard.mobile.playback.QueueEditorTest", "dev.sfg.orchard.mobile.playback.PlaylistBlendTest",
                "dev.sfg.orchard.mobile.listening.ListeningAccumulatorTest", "dev.sfg.orchard.mobile.listening.ListeningSessionTest"], check=True, cwd=ROOT)
