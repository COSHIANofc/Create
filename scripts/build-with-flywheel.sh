#!/usr/bin/env bash
# Build a pinned Flywheel source revision locally, then package Create with it.
# The normal Create build remains unchanged when the optional properties are absent.
set -euo pipefail
if [[ $# -lt 2 || ! $1 =~ ^[0-9a-f]{40}$ || ! $2 =~ ^[0-9]+\.[0-9]+\.[0-9]+[-.a-zA-Z0-9]*$ ]]; then
  printf 'Usage: %s <Flywheel 40-char commit SHA> <temporary Flywheel Maven version> [Create Gradle options...]\n' "$0" >&2
  exit 2
fi
commit=$1
version=$2
shift 2
root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
: "${JAVA_HOME:?Set JAVA_HOME to a JDK 17 installation (Azul Zulu recommended).}"
[[ -x "$JAVA_HOME/bin/java" && -x "$JAVA_HOME/bin/javac" ]]
"$JAVA_HOME/bin/java" -version 2>&1 | grep -q 'version "17\.' || { printf 'Use JDK 17.\n' >&2; exit 2; }
export PATH="$JAVA_HOME/bin:$PATH"
workspace="$(mktemp -d "${TMPDIR:-/tmp}/create-flywheel-build.XXXXXXXX")"
source_dir="$workspace/flywheel"
maven_dir="$workspace/maven"
mkdir -p "$maven_dir"
printf 'Validation workspace: %s\n' "$workspace"
# Do not change the user's other checkout, Git config, or any remote refs.
git init "$source_dir"
git -C "$source_dir" remote add origin https://github.com/COSHIANofc/Flywheel.git
git -C "$source_dir" fetch --depth=1 origin "$commit"
git -C "$source_dir" checkout --detach FETCH_HEAD
[[ "$(git -C "$source_dir" rev-parse HEAD)" == "$commit" ]]
# The Fabric project reads source sets from common at configuration time.
# Configure only those modules, since Forge and Vanillin are not needed here.
printf '%s\n' 'gradle.beforeProject { p -> if (p.path == ":fabric") { p.evaluationDependsOn(":common") } }' > "$workspace/fabric-only.init.gradle"
(cd "$source_dir" && RELEASE=true ./gradlew :fabric:build :fabric:publishToMavenLocal \
  --init-script "$workspace/fabric-only.init.gradle" --configure-on-demand --no-daemon \
  -Pflywheel_group=dev.coshian.flywheel -Pflywheel_version="$version" \
  -Dmaven.repo.local="$maven_dir")
jar="$maven_dir/dev/coshian/flywheel/flywheel-fabric-1.20.1/$version/flywheel-fabric-1.20.1-$version.jar"
[[ -s "$jar" ]]
create_build_dir="$workspace/create-build"
(cd "$root" && ./gradlew build -PforkFlywheelRepo="$maven_dir" -PforkFlywheelVersion="$version" "$@" -PforkBuildDir="$create_build_dir")
# Verify the included Flywheel bytes, not merely the dependency declaration.
python3 - "$create_build_dir/libs" "$jar" <<'PY'
import hashlib, io, json, pathlib, sys, zipfile
out, jar = map(pathlib.Path,sys.argv[1:]); expected=hashlib.sha256(jar.read_bytes()).hexdigest()
with zipfile.ZipFile(jar) as source:
    meta=json.loads(source.read('fabric.mod.json'))
    if meta.get('id') != 'flywheel': raise SystemExit('Unexpected Flywheel mod id')
matched=[]
for file in sorted(out.glob('*.jar')):
    with zipfile.ZipFile(file) as z:
        if 'fabric.mod.json' not in z.namelist():continue
        m=json.loads(z.read('fabric.mod.json'))
        if m.get('id')!='create':continue
        nested=[]
        for item in m.get('jars',[]):
            path=item.get('file','')
            if path not in z.namelist():continue
            data=z.read(path)
            try:
                with zipfile.ZipFile(io.BytesIO(data)) as inner:
                    im=json.loads(inner.read('fabric.mod.json'))
                    if im.get('id')=='flywheel':nested.append((path,hashlib.sha256(data).hexdigest()))
            except (KeyError,zipfile.BadZipFile):continue
        if len(nested)==1 and nested[0][1]==expected:
            matched.append(file)
if len(matched)!=1:raise SystemExit(f'Expected exactly one Create distribution with the exact forked Flywheel, found {len(matched)}')
print(f'Create JAR: {matched[0]}')
print(f'Flywheel SHA-256: {expected}')
PY
printf 'Flywheel source: %s\nBuild workspace retained: %s\n' "$commit" "$workspace"
