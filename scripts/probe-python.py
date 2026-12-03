"""Report the dependencies used by the simulation test runner."""

import sys

try:
    import matplotlib
    import pytest
except ModuleNotFoundError as error:
    print(f"Missing Python module: {error.name}")
    sys.exit(2)

print(f"Python {sys.version.split()[0]}, pytest {pytest.__version__}, Matplotlib {matplotlib.__version__}")
