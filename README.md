# <img src="plogo2.png" width="40px" alt="Logo"> BreezeFX
A complete implementation of the Breeze theme for JavaFX aiming to unify the experience of java applications with the Plasma Desktop. <br><img src="https://img.shields.io/badge/Requires%3A-Java%2021%2B-black?labelColor=orange&logo=openjdk&logoColor=white">
# How to use & functionality 
- Import `com.anglaro.breezefx.BreezeFX` on your App.java
- Then simply call `BreezeFX.apply(scene)` after your loadFXML call
- It automatically syncs to system's color scheme from the control center both (colors and dark mode) at runtime
- It sucessfully themes most of javafx controls as needed as well as KDE-icon alert dialogs and the color picker.
- By calling `BreezeFX.returnURI()` Generates (or retrieves the cached) Breeze stylesheet matching the current KDE Plasma color scheme and returns its file URI. (It acts as a fallback that gets applied only on startup)

# Limitations of this library 
Unfortunately, some advanced details like checkboxes/radiobuttons on popup menus or even x tab button hover could not be rendered by css because of java's limitations thus, the library contains theese assets as pngs.

# Trying a demo
Download and run `demo.fxml` to try it out

# Screenshots
<img src="overview.png" width="80%" alt="BreezeFX Overview">
<img src="menus.png?v=2" width="81%" alt="BreezeFX Popup">

## License & Attribution
This project is licensed under the **GNU Lesser General Public License v2.1** (`LGPL-2.1`) — see the [LICENSE](LICENSE) file for details.

### Upstream Credits
* UI styling, control behavior, and visual assets in this library are adapted by the **KDE Breeze** theme (`breeze-gtk` / `breeze-icons`) by the KDE community.
* See [CREDITS.md](CREDITS.md) for asset notes and upstream license details.

*Disclaimer: BreezeFX is an independent community project and is not officially affiliated with or endorsed by KDE.*
