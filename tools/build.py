"""Build DogServerCore from source through the verified offline Gradle Wrapper.

The historical rc14+ASM assembler is archived for audit only at
migration/stage2/B16/legacy-build.py.txt; it is not a build input.
"""
from pathlib import Path
import runpy

runpy.run_path(str(Path(__file__).with_name("run_gradle.py")), run_name="__main__")
