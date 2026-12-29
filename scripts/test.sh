#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p out
python3 tests/profiles.py
bash scripts/kws-test.sh
python3 scripts/export_course_tts.py --check
python3 scripts/sync_course_tts.py --check --out out/course-tts
python3 tests/course_tts_test.py
kotlinc android/src/net/appsvc/bud/learning/{FamilyPlay,CoursePack}.kt tests/FamilyPlayTest.kt -include-runtime -d out/family.jar
java -jar out/family.jar
(cd agent && go mod verify && go vet -tags=sqlite_omit_load_extension ./... && go test -tags=sqlite_omit_load_extension -count=1 -race -timeout 60s -v ./...)
kotlinc android/src/net/appsvc/bud/{voice/VadSegment,voice/ChildAge,voice/Usage,playback/Clock,playback/Snapshot,catalog/Song,ui/Viewport}.kt tests/{Clock,VadSegment}Test.kt -include-runtime -d out/clock.jar
java -cp out/clock.jar ClockTestKt
java -cp out/clock.jar VadSegmentTestKt
src=android/src/net/appsvc/bud
kotlinc "$src"/catalog/{Song,Catalog,LibraryMatch,Recommendations}.kt tests/{Catalog,Match,Recommendations}Test.kt -include-runtime -d out/catalog.jar
java -cp out/catalog.jar CatalogTestKt
java -cp out/catalog.jar MatchTestKt
java -cp out/catalog.jar RecommendationsTestKt
kotlinc "$src"/{ui/child/BudMotion,ui/QuietInput,playback/Clock,playback/VolumeScale,voice/ConversationPolicy,voice/SpeechEnvelope,voice/WakeBuffer,voice/ActiveTime,voice/KwsSilenceGate}.kt tests/{PowerVoice,BudMotion}Test.kt -include-runtime -d out/policy.jar
java -cp out/policy.jar BudMotionTestKt
java -cp out/policy.jar PowerVoiceTestKt
kotlinc "$src"/learning/Rhymes.kt "$src"/catalog/Song.kt tests/LessonPlanTest.kt -include-runtime -d out/lessons.jar
java -jar out/lessons.jar
kotlinc "$src"/access/PlayWindow.kt tests/AccessTest.kt -include-runtime -d out/access.jar
java -jar out/access.jar
