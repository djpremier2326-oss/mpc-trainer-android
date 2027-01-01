set -eu
cd scripts/upgrade
tools=$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
jar="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p classes
javac --release 11 -classpath "$jar" -d classes UpgradeProbe.java
"$tools/d8" --min-api 35 --lib "$jar" classes/com/bytbeat/upgrade/*.class
"$tools/aapt2" link -I "$jar" --manifest AndroidManifest.xml -A assets -o probe.apk
zip -q probe.apk classes.dex
"$tools/apksigner" sign --ks ../../planner-debug.keystore --ks-pass pass:android probe.apk
adb install -r ../../baseline/downloads/raspisanie-2.3.196.apk
adb install -r probe.apk
probe(){
 adb shell am instrument -w -e phase "$1" com.bytbeat.upgrade/.UpgradeProbe | tee result.txt
 grep -q 'upgrade="PASS"' result.txt
}
probe seed
for apk in ../../previous/*.apk ../../raspisanie-2.3.226.apk;do
 adb install -r "$apk"
 probe check
done
adb shell am force-stop com.bytbeat.dayplan
probe glass
for theme in day notes calendar glass0 glass650; do
 adb pull "/sdcard/Android/data/com.bytbeat.dayplan/files/$theme.png" "../../$theme.png"
done
