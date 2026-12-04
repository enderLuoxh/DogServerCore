"""Compatibility entry retained; verified Gradle Wrapper is now the only launcher."""
from pathlib import Path
import runpy
runpy.run_path(str(Path(__file__).with_name('run_gradle.py')),run_name='__main__')
