# Working on RaidenX

Start each change from an up-to-date `main` on a fresh `feature/<topic>`
or `fix/<topic>` branch. Use a separate `release/<version>` branch for
each release. Push the branch and include the checks you ran and their
results in the pull request. Merge into `main` after the checks pass.

Add a regression test for each bug fix and cover new behavior with tests.
Run focused tests while editing, then check the shared game code and both
launchers from the repository root in PowerShell.

```powershell
.\gradlew.bat :core:test :desktop:classes :app:testDebugUnitTest :app:assembleDebug
```

For Android UI, input or lifecycle changes, run
`.\gradlew.bat :app:connectedDebugAndroidTest` on a device or emulator.
For releases, also build and check the bundle.

```powershell
.\gradlew.bat :app:bundleRelease
python tools/verify_android_package.py app/build/outputs/apk/debug/app-debug.apk app/build/outputs/bundle/release/app-release.aab
```

Runtime assets belong in `core/assets`. The core tests read selected JSON
and CSV fixtures from `reverse_engineering/reference`. Add a new fixture
only when a test needs it, and stage its exact path with `git add -f --`
after reviewing the contents. Keep other reference exports, signing keys,
local settings, the source SWF, recordings and build outputs out of Git.
