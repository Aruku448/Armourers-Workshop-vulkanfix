# generate
set -e
. ./scripts/versions.sh

for version_dir in $(root_version_dirs); do
  ./gradlew --no-daemon -p "$version_dir"
  ./gradlew --no-daemon configureLaunch
done
