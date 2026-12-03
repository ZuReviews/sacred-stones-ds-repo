# Mock UI tests

Playwright scripts that load `assets/index.html` with a fake `window.Native` (built from a synthetic ROM and RAM image) and print what the
page shows. They exercise the page only: nothing here runs the real emulator, the native library or the network.

    pip install playwright && playwright install chromium
    python3 ui_base.py       # cursor, roster, enemies, danger map, supports, growths
    python3 ui_ra_gear.py    # gear menu, RetroAchievements sign-in and toasts, LCD3x/ambient/font toggles
    python3 ui_forecast.py   # enemy card with the battle forecast

Screenshots go to /tmp. The numbers in `ui_forecast.py` were checked by hand against the formulas, not against the game.
