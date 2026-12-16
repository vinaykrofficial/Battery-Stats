# Mandatory BatteryTracker Design & Animation Rules
Always apply `DESIGN_SYSTEM.md` across all UI, font, custom icon, onboarding, and animation work, following:
- `vercel-labs/agent-skills` & `emilkowalski/skills` (sub-300ms ease-out transitions, `0.95f->1f` micro-scales, compositor transforms, `tnum`, reduced-motion support, hairline `1dp` borders, zero raw UI emojis)
- `motiondivision/motion`, `franciscop/ola`, `juliangarnier/anime`, `CreateJS/TweenJS`, `jeremyckahn/shifty` (staggered springs, continuous numeric interpolation)
- `konvajs/konva`, `airbnb/lottie-web`, `mattdesl/gifenc` (zero-GC multi-layer Canvas vector choreography & custom rounded geometric icon sets)
- Maintain `Plus Jakarta Sans` (`@font/plus_jakarta`) and the 4-page interactive `OnboardingActivity` for first-time users.
