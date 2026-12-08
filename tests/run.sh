#!/usr/bin/env bash
# Test the writing and restoring on pretend drives (files). No real drive is touched.
# Run: nix-shell -p jdk17 dosfstools mtools util-linux --run tests/run.sh
set -euo pipefail
cd "$(dirname "$0")/.."
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
P=io/github/jhdrummer3/usbutility
javac -d "$T/c" src/$P/{Pipe,Disk,Jobs}.java tests/java/$P/CoreTest.java
java -cp "$T/c" io.github.jhdrummer3.usbutility.CoreTest "$T"
for f in "$T"/fat*; do
  sfdisk -d "$f" | grep -q 'start= *2048.*type=c' || { echo "FAIL partition table $f"; exit 1; }
  mdir -i "$f@@1M" :: | grep -q 'USB DRIVE' || { echo "FAIL label $f"; exit 1; }
  echo hello > "$T/hello.txt"; mcopy -i "$f@@1M" "$T/hello.txt" ::
  size=$(( $(sfdisk -d "$f" | sed -n 's/.*size= *\([0-9]*\).*/\1/p') * 512 ))
  dd if="$f" of="$T/part" bs=1M skip=1 conv=sparse status=none; truncate -s "$size" "$T/part"
  fsck.fat -n "$T/part" || { echo "FAIL fsck $f"; exit 1; }
  rm -f "$T/part" "$f"
done
echo "All tests passed."
