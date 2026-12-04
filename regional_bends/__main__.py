"""Command-line entry point for a local regional inventory."""

import argparse
import json
from pathlib import Path
import sys
from time import perf_counter
from xml.etree.ElementTree import ParseError

from pyproj.exceptions import ProjError

from .build import build


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    command = commands.add_parser("build")
    for name in ("region", "output", "review"):
        command.add_argument("--" + name, type=Path, required=name != "review")
    args = parser.parse_args()
    start = perf_counter()
    try:
        package, quality, stale = build(args.region, args.output, args.review)
    except (ValueError, OSError, KeyError, TypeError, ArithmeticError, ParseError, ProjError) as exc:
        print(f"Build failed: {exc}", file=sys.stderr)
        return 1
    print(json.dumps({"package_id": package, "quality": quality, "stale_private_decisions": stale,
                      "elapsed_seconds": round(perf_counter()-start, 3)}, sort_keys=True))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
