# Bunshin

Android card-game battle tracker and cost calculator.

## Implemented

- Register unlimited named decks with 12 card-name slots each.
- Choose a registered deck before starting a match.
- Enter the opponent's three revealed cards using an in-app numeric keypad.
- Calculate card cost as attack + defense + speed - growth.
- Select growth values 3, 0, 1, or 2 (3 is preselected).
- Classify cards automatically as attack, defense, speed, or balanced.
- Track revealed cards used, additional cards used, total used cost, remaining cost out of 155, card-type counts, and the remaining budget excluding the three revealed cards.
- Show a draggable floating summary over other apps. The floating summary can reopen Bunshin and be refreshed from the battle screen.
- Store registered decks locally on the device.

## Build APK

GitHub Actions runs the Android debug build on pushes to `main` and pull requests. Download the `bunshin-debug-apk` artifact from the completed workflow run.

## Notes

The floating window currently provides a compact live-summary surface and a shortcut back to the full app. Card registration and editing are performed in the main app.
