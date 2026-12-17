"""Measure a warm incremental Gradle build after changing one controller's method body."""

import json
import subprocess
import tempfile
import time
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
PROJECTS = ("vaxcer-app", "vaxcer-ksp-app")


def compile_app(project, init_script, source_dir):
    task = f":benchmarks:{project}:compileKotlin"
    command = [
        str(ROOT / "gradlew"), "--offline", "--no-build-cache", "--console=plain",
        "-I", str(init_script), f"-PbuildTimingSource={source_dir}", task,
    ]
    start = time.perf_counter()
    result = subprocess.run(command, cwd=ROOT, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    seconds = time.perf_counter() - start
    required = [task]
    if project == "vaxcer-ksp-app":
        required.append(":benchmarks:vaxcer-ksp-app:kspKotlin")
    lines = result.stdout.splitlines()
    if result.returncode or any(f"> Task {name}" not in lines for name in required):
        raise RuntimeError(f"Expected the compiler to execute {required}.\n{result.stdout}")
    return round(seconds, 3)


def main():
    with tempfile.TemporaryDirectory() as temp:
        source_dir = Path(temp) / "src"
        source_dir.mkdir()
        init_script = Path(temp) / "source.gradle"
        init_script.write_text("""gradle.beforeProject { p ->
    if (p.path in [':benchmarks:vaxcer-app', ':benchmarks:vaxcer-ksp-app']) {
        def sourceDir = new File(p.property('buildTimingSource'))
        p.layout.buildDirectory.set(new File(sourceDir.parentFile, p.name))
        p.plugins.withId('org.jetbrains.kotlin.jvm') {
            p.kotlin.sourceSets.getByName('main').kotlin.srcDir(sourceDir)
        }
    }
}
""")
        source = source_dir / "BuildTimingController.kt"
        results = []
        for revision in range(5):
            source.write_text(f"""package bench

import org.vaxcer.web.annotation.Controller
import org.vaxcer.web.annotation.GetMapping

@Controller
class BuildTimingController {{
    @GetMapping("/build-timing")
    fun version(): Int = {revision}
}}
""")
            order = PROJECTS if revision % 2 else reversed(PROJECTS)
            for project in order:
                seconds = compile_app(project, init_script, source_dir)
                if revision:  # The first build populates the compiler caches for both applications.
                    results.append({"round": revision, "project": project, "wall_seconds": seconds})
        print(json.dumps(results, indent=2))


if __name__ == "__main__":
    main()
