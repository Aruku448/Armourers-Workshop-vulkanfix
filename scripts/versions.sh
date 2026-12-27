# Only targets with both loader configurations support switching the root build.
root_version_dirs() {
  for dir in versions/[0-9]*.[0-9]*; do
    if [ -f "$dir/fabric/gradle.properties" ] && [ -f "$dir/forge/gradle.properties" ]; then
      echo "$dir"
    fi
  done
}
