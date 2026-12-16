# BatteryTracker Design & Motion System

All UI, typography, custom vector icons, animations, and first-time onboarding screens in this repository MUST follow the design engineering and motion standards drawn from the reference repositories below:

## Reference Repositories
- **Design Craft & UI Guidelines**: `vercel-labs/agent-skills`, `emilkowalski/skills`
- **Motion Physics & Value Interpolation**: `motiondivision/motion`, `franciscop/ola`, `juliangarnier/anime`, `CreateJS/TweenJS`, `jeremyckahn/shifty`
- **Canvas, Vector & Keyframe Choreography**: `konvajs/konva`, `airbnb/lottie-web`, `mattdesl/gifenc`

## Core Standards

1. **Typography (`Plus Jakarta Sans` + `tnum`)**
   - Every screen inherits `@font/plus_jakarta` (Regular 400 through ExtraBold 800) via `Theme.BatteryTracker`.
   - All numeric counters, percentages, currents (`mA`), voltages (`V`), wattages (`W`), durations, and dates MUST use `android:fontFeatureSettings="tnum"` (`tabular-nums`) to prevent horizontal jitter during live updates.

2. **Iconography (Unified Custom Vector Icon Set)**
   - Never use raw Unicode emojis (`🔋`, `⚡`, `🔌`, `🌙`, etc.) anywhere in layouts or UI text.
   - Use crisp rounded-stroke (`1.8dp–2dp`, `strokeLineCap="round"`, `strokeLineJoin="round"`) geometric vector drawables on a `24dp` grid and brand-matched vector logos.

3. **Animation & Performance Budgets (`emilkowalski/skills` + `vercel-labs/agent-skills`)**
   - Keep UI entrance/state transitions **under 300ms** (`180ms–260ms`) using ease-out quint/expo curves (`(0.22, 1, 0.36, 1)`, `(0.16, 1, 0.3, 1)`). Never use `ease-in` on entering elements.
   - Animate compositor-friendly transform properties (`translationY`, `scaleX`, `scaleY`, `alpha`) — never scale from `0f` (use `0.95f -> 1f`), and never re-layout bounds mid-animation unless required.
   - Respect `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` (`MotionUtils.isReducedMotionEnabled`) for accessibility (`prefers-reduced-motion`).
   - All Canvas animations (`AnimatedBatteryView`, `BatteryFlowAnimationView`, `OnboardingIllustrationView`, `ChargingTimelineView`) must pre-allocate `Paint`, `Path`, and `RectF` objects outside `onDraw` for zero-GC 60/120Hz fluidity.
   - Use `MotionUtils.animateInt` / `MotionUtils.animateFloat` (`franciscop/ola` smooth numeric interpolation) for changing telemetry values rather than abrupt text snaps.

4. **First-Time User Onboarding (`OnboardingActivity`)**
   - Show the 4-page choreographed onboarding flow (`OnboardingActivity` + `OnboardingIllustrationView`) on initial app launch (`!ThemeManager.hasCompletedOnboarding`) with parallax ViewPager transitions, animated indicator pills, and replay access from **Settings → Replay App Intro**.
