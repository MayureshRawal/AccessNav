package com.mayureshraval.accessnav.ui

/**
 * Every setting a rider might look for, with where it lives and other words
 * people use for it, for the search box at the top of Settings. Free of
 * Android so the matching can be tested.
 */
object SettingsIndex {

    /** Where a result leads. */
    sealed interface Target {
        data class Page(val key: String) : Target
        data class Bike(val section: Int) : Target
        data object Trips : Target
        data object Checklist : Target
        data class Studio(val section: String) : Target
        data object Offline : Target
        data object About : Target
    }

    data class Entry(
        val title: String,
        val detail: String,
        val path: String,
        val target: Target,
        /** Other words for it: what a rider might type instead. */
        val words: String = "",
        /** On-screen label, with | separated alternatives or conditional fallbacks. */
        val anchor: String = title,
    )

    private const val BIKE_FUEL = 0
    private const val BIKE_SERVICE = 1

    private fun page(key: String) = Target.Page(key)

    private val originalEntries: List<Entry> = listOf(
        // Rider
        Entry("Rider Name", "Shown on the dash when it connects", "Settings › Rider", page(SettingsKeys.RIDER), "name profile me avatar photo picture"),
        Entry("Change Bike", "Pick a different bike or pair again", "Settings › Rider", page(SettingsKeys.RIDER), "model pair scan suzuki access"),
        // Dash & Maps
        Entry("Speed Alert", "The dash warns above a speed", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "overspeed limit fast warning kmh"),
        Entry("Startup Animation", "Spins the arrow after Welcome", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "welcome spin intro boot"),
        Entry("Startup Greeting", "Your text on the dash at switch-on", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "welcome hello name caller message"),
        Entry("Map Provider", "Choose Google Maps, MapLibre or Offline map", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "switch map engine provider vector"),
        Entry("Offline Downloads", "Manage saved tiles and show downloaded coverage in Maps", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "download cache map area region airplane offline"),
        Entry("Google Maps API Key", "On-device key for 3D map & routes", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "maps api key demo google routes 3d"),
        Entry("Maps Daily Limit", "Soft daily limit for 3D API uses", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "maps quota limit daily api"),
        Entry("Google Maps API Keys", "Manage the on-device API key pool", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "maps api keys google credentials multiple rotate"),
        Entry("Greeting Duration", "Choose how long the startup greeting stays on the dash", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "shown for seconds duration time"),
        // Calls
        Entry("Missed Calls From Saved Contacts Only", "Missed calls from unsaved numbers stay on the phone", "Settings › Calls", page(SettingsKeys.CALLS), "unknown unsaved number stranger missed contacts only"),
        Entry("Call Alerts", "Incoming and missed calls on the dash", "Settings › Calls", page(SettingsKeys.CALLS), "phone ring caller whatsapp missed incoming"),
        Entry("Missed While Parked", "Missed calls from while the bike was off", "Settings › Calls", page(SettingsKeys.CALLS), "parked off away later next ride old expire"),
        Entry("Reject Unknown Callers", "Decline numbers not in your contacts", "Settings › Calls", page(SettingsKeys.CALLS), "block spam decline unknown numbers telemarketing contacts"),
        Entry("Allow Repeat Callers", "A second call within 5 min rings through", "Settings › Calls", page(SettingsKeys.CALLS), "urgent emergency again twice"),
        Entry("Show Rejected On Dash", "REJECTED on the dash's message screen", "Settings › Calls", page(SettingsKeys.CALLS), "rejected declined"),
        // Messages
        Entry("Unread While Parked", "Unread messages from while the bike was off", "Settings › Messages", page(SettingsKeys.MESSAGES), "parked off away later next ride old expire whatsapp"),
        Entry("Message Alerts", "New WhatsApp alerts on the dash", "Settings › Messages", page(SettingsKeys.MESSAGES), "sms text whatsapp chat notification envelope"),
        Entry("Unread From Saved Contacts Only", "Messages from unsaved numbers pop up, but don't stay as unread", "Settings › Messages", page(SettingsKeys.MESSAGES), "unknown unsaved number stranger contacts only filter"),
        Entry("Auto-Reply While Riding", "Answers WhatsApp chats for you", "Settings › Messages", page(SettingsKeys.MESSAGES), "autoreply reply busy riding respond away"),
        // Appearance
        Entry("Theme", "System, Light, Midnight, AMOLED, Neumorphism, Glassmorphism, Skeuomorphism, Polymorphism", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "dark mode light amoled black night midnight neumorphism glassmorphism skeuomorphism polymorphism"),
        Entry("Accent", "The app's colour", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "color colour wallpaper aurora ember viridian ultraviolet solar"),
        Entry("Font Style", "System, Rounded, Serif, Monospace, Condensed or an imported font", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "typography typeface font family custom ttf otf"),
        Entry("Reset Typography", "Restore System font and default text controls", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "reset default original clear imported font"),
        Entry("Import Custom Font", "Load a TTF, OTF or TTC font from this phone", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "upload browse file font family"),
        Entry("Font Size", "Scale text throughout the app", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "text bigger smaller size scale zoom"),
        Entry("Font Opacity", "Adjust text transparency", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "transparent visibility alpha fade"),
        Entry("Line Spacing", "Adjust vertical spacing between text lines", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "line height leading paragraph gap"),
        Entry("Letter Spacing", "Adjust the gap between characters", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "tracking kerning character gap"),
        Entry("Custom Background Image", "Choose the image used by the personalized launch screen", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "wallpaper photo picture launch screen background"),
        Entry("Background Colour", "Choose the custom image theme background colour", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "color colour base"),
        Entry("Secondary Accent", "Set the secondary theme accent colour", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "color colour accent gradient"),
        Entry("Highlight Colour", "Set the highlight theme colour", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "color colour highlight"),
        Entry("Text Colour", "Smart contrast chooses light or dark text automatically", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "light dark contrast"),
        Entry("Voice Turn Prompts", "Speak navigation turns in your earphones", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "navigation voice speech audio spoken directions"),
        Entry("Speech Volume", "Navigation prompt loudness", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "voice volume loudness sound"),
        Entry("Speech Voice", "Choose the English navigation voice", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "tts text to speech accent language"),
        Entry("In-App Music Controls", "Show track and playback controls on Maps and Ride", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "music player media spotify play pause skip"),
        Entry("Ask Destination On Google Maps Nav", "Offer to draw the route when Google Maps navigation starts", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "google maps route destination import"),
        Entry("Backup Folder", "Choose where backups are saved", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "directory location drive storage"),
        Entry("Auto-Reply Contacts Only", "Limit riding auto-replies to saved contacts", "Settings › Messages", page(SettingsKeys.MESSAGES), "whatsapp reply saved numbers filter"),
        Entry("Reply Message", "Edit the message sent by riding auto-reply", "Settings › Messages", page(SettingsKeys.MESSAGES), "automatic response text custom message"),
        Entry("Reply Again After", "Choose how often an auto-reply can repeat", "Settings › Messages", page(SettingsKeys.MESSAGES), "once per chat minutes frequency repeat interval"),
        // Connection
        Entry("Connect Automatically", "On ignition and after the phone restarts", "Settings", page(SettingsKeys.MENU), "auto connect bluetooth boot start"),
        Entry("Wake On Ignition", "Sleeps while parked, wakes at switch-on", "Settings", page(SettingsKeys.MENU), "battery sleep companion parked ignition"),
        Entry("Setup Checklist", "Permissions and battery, all in one place", "Settings", Target.Checklist, "permission bluetooth notification access location battery unrestricted optimization contacts caller name ride connect suzuki uninstall fix problem"),
        // Backup and updates
        Entry("Back Up Now", "Everything in one zip", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "backup save export drive"),
        Entry("Restore From Backup", "Bring everything back from a zip", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "restore import new phone"),
        Entry("Back Up After Every Trip", "A fresh backup each time a ride is saved", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "auto backup automatic"),
        Entry("Check For Updates", "Look for a new version", "Settings › Updates", page(SettingsKeys.UPDATES), "update upgrade new version download install"),
        Entry("Check On Launch", "Once a day, when the app opens", "Settings › Updates", page(SettingsKeys.UPDATES), "auto update"),
        // Troubleshooting
        Entry("Dash Test", "Check turn icons and text on your dash", "Settings › Troubleshooting", page(SettingsKeys.TROUBLESHOOTING), "test icons arrows display"),
        Entry("Traffic Side", "Left or right: roundabout and U-turn icons", "Settings › Troubleshooting", page(SettingsKeys.TROUBLESHOOTING), "left right hand drive roundabout uturn"),
        Entry("Log", "View or share what the app did", "Settings › Troubleshooting", page(SettingsKeys.TROUBLESHOOTING), "logs debug bug report problem"),
        // Bike tab
        Entry("Tank Size", "Litres your tank holds", "Bike › Fuel", Target.Bike(BIKE_FUEL), "fuel petrol tank litres capacity"),
        Entry("Reserve", "Litres left when the last bar blinks", "Bike › Fuel", Target.Bike(BIKE_FUEL), "fuel petrol reserve low last bar"),
        Entry("Ask At Refill", "Litres and amount after a refill", "Bike › Fuel", Target.Bike(BIKE_FUEL), "fuel petrol refill pump price cost amount"),
        Entry("Low Range Warning", "Warns on the Ride tab below some km", "Bike › Fuel", Target.Bike(BIKE_FUEL), "fuel petrol range low empty warning"),
        Entry("Mileage", "km/l, cost per km and range", "Bike › Fuel", Target.Bike(BIKE_FUEL), "fuel petrol economy kmpl average bars"),
        Entry("Service Reminders", "Engine oil, service, gear oil and belt reminders", "Bike › Service", Target.Bike(BIKE_SERVICE), "maintenance oil service gear belt filter reminder"),
        Entry("Papers", "PUC, insurance and licence, with expiry reminders", "Bike › Service", Target.Bike(BIKE_SERVICE), "documents puc pollution insurance licence license dl rc expiry"),
        // Trips tab
        Entry("Record Trips", "Save each ride", "Trips", Target.Trips, "ride history log record"),
        Entry("Record Route", "Draw each ride on a map", "Trips", Target.Trips, "gps map route location track"),
        Entry("Trip Places", "Where each ride starts and ends", "Trips", Target.Trips, "places location start end address"),
    )

    private val anchors = mapOf(
        "Google Maps API Key" to "Google Maps API Keys",
        "Greeting Duration" to "Greeting Duration|Shown for|Startup Greeting",
        "Theme" to "Colour Mode",
        "Custom Background Image" to "Choose background image|Change background image",
        "Background Colour" to "Background",
        "Secondary Accent" to "Secondary accent",
        "Highlight Colour" to "Highlight",
        "Text Colour" to "Smart text contrast",
        "Font Style" to "Font style",
        "Reset Typography" to "Reset typography to System defaults",
        "Import Custom Font" to "Import TTF / OTF font|Replace imported font",
        "Offline Downloads" to "Manage offline maps",
        "Map Provider" to "Preferred online provider",
        "Missed While Parked" to "Show On The Next Ride",
        "Unread While Parked" to "Show On The Next Ride",
        "Show Rejected On Dash" to "Show On Dash|Reject Unknown Callers",
        "Allow Repeat Callers" to "Allow Repeat Callers|Reject Unknown Callers",
        "Auto-Reply Contacts Only" to "Contacts Only|Auto-Reply While Riding",
        "Reply Message" to "Reply|Auto-Reply While Riding",
        "Reply Again After" to "Reply Again After|Auto-Reply While Riding",
        "Back Up Now" to "Back Up To Folder Now",
        "Back Up After Every Trip" to "Auto-Backup Rides & Engine Off",
        "Log" to "View Log"
    )

    // Static, audited labels only. Never index live view trees, user values, names,
    // configured API keys, file paths or profile names. Nested editor actions are
    // discovered here but remain deliberate user actions in the original screen.
    private val detailedEntries = listOf(
        Entry("Rider & Bike", "", "Settings › Rider", page(SettingsKeys.RIDER), "rider profile name photo avatar bike pair", "Rider Name"),
        Entry("Appearance", "", "Settings", page(SettingsKeys.APPEARANCE), "theme design colours typography", "Appearance"),
        Entry("Navigation & Voice", "", "Settings", page(SettingsKeys.DASH), "navigation dash welcome speed voice", "Navigation & Voice"),
        Entry("Maps & Offline Downloads", "", "Settings", page(SettingsKeys.MAPS), "map settings downloads offline", "Maps & Offline Downloads"),
        Entry("Launch Screen Studio", "", "Settings", page(SettingsKeys.LAUNCH), "launch opening splash intro design", "Launch Screen Studio"),
        Entry("Calls", "", "Settings", page(SettingsKeys.CALLS), "call ringtone incoming missed rejection", "Calls"),
        Entry("Messages", "", "Settings", page(SettingsKeys.MESSAGES), "text whatsapp auto reply", "Messages"),
        Entry("Backup & Restore", "", "Settings", page(SettingsKeys.BACKUP), "backup export restore", "Backup & Restore"),
        Entry("Updates", "", "Settings", page(SettingsKeys.UPDATES), "version update download install", "Updates"),
        Entry("Troubleshooting", "", "Settings", page(SettingsKeys.TROUBLESHOOTING), "debug support test logs", "Troubleshooting"),
        Entry("Add Google Maps API Keys", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "credentials add key pool", "Google Maps API Keys"),
        Entry("Reset API Key Exhaustion / 429 Status", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "quota exhausted reset error key pool", "Google Maps API Keys"),
        Entry("Clear API Key Pool", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "remove delete API keys", "Google Maps API Keys"),
        Entry("Remove Individual API Key", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "remove delete from pool", "Google Maps API Keys"),
        Entry("Navigation Voice — India", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "speech English Indian TTS", "Speech Voice"),
        Entry("Navigation Voice — UK", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "speech British English TTS", "Speech Voice"),
        Entry("Navigation Voice — US", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "speech American English TTS", "Speech Voice"),
        Entry("Navigation Speech Volume — Low / Medium / High", "", "Settings › Navigation & Voice", page(SettingsKeys.DASH), "loud quiet sound", "Speech Volume"),
        Entry("Online / Downloaded Map", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "use online map use downloaded map force offline provider", "Use online map|Use downloaded map"),
        Entry("Preferred Online Provider", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "switch Google MapLibre engine", "Preferred online provider"),
        Entry("Google Maps Provider", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "Google online maps", "Google Maps"),
        Entry("MapLibre Provider", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "MapLibre OSM vector online provider", "MapLibre"),
        Entry("Map Appearance", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "light dark satellite theme", "Map appearance"),
        Entry("Light Map", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "day style", "Light"),
        Entry("Dark Map", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "grey gray night style", "Dark"),
        Entry("Satellite Map", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "imagery MBTiles import", "Satellite|Import imagery"),
        Entry("3D Buildings & Elevated Roads", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "flyover bridge height buildings", "3D buildings & elevated roads"),
        Entry("3D Tilt", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "pitch perspective angle", "3D tilt"),
        Entry("Map Vehicles", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "Google maps simulated cars traffic vehicle simulation", "Map vehicles"),
        Entry("Live Traffic", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "online congestion traffic line", "Live traffic"),
        Entry("Automatically Switch to Offline Maps", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "auto saved fallback network", "Automatically switch to offline maps"),
        Entry("Manage Offline Maps", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "saved downloads storage regions", "Manage offline maps"),
        Entry("Show Downloaded Coverage", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "saved map boundary areas", "Show downloaded coverage"),
        Entry("Minimal HUD Mode", "", "Settings › Maps & Offline Downloads", page(SettingsKeys.MAPS), "compact simple arrow small map dashboard", "Minimal HUD mode"),
        Entry("Reject Unknown Callers — When", "", "Settings › Calls", page(SettingsKeys.CALLS), "while riding always timing", "When|Reject Unknown Callers"),
        Entry("Missed Calls — Show On The Next Ride", "", "Settings › Calls", page(SettingsKeys.CALLS), "parked never 30 min 1 hour always", "Show On The Next Ride"),
        Entry("Allow Contacts Permission", "", "Settings › Calls", page(SettingsKeys.CALLS), "unknown caller contacts saved number", "Allow|Reject Unknown Callers"),
        Entry("How Unknown Callers Are Spotted", "", "Settings › Calls", page(SettingsKeys.CALLS), "how rejection works information", "How Unknown Callers Are Spotted"),
        Entry("Unread Messages — Show On The Next Ride", "", "Settings › Messages", page(SettingsKeys.MESSAGES), "parked never 30 min 1 hr always", "Show On The Next Ride"),
        Entry("How Auto-Reply Works", "", "Settings › Messages", page(SettingsKeys.MESSAGES), "automatic WhatsApp reply information", "How Auto-Reply Works"),
        Entry("Theme Style", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "graphic visual theme built in artwork", "Theme Style"),
        Entry("Classic", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "classic app graphics theme", "Classic"),
        Entry("Preview Launch Wallpaper", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "preview theme animation wallpaper", "Preview launch wallpaper|Theme Style"),
        Entry("Colour Mode", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "light dark system night theme", "Colour Mode"),
        Entry("Decoration Intensity", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "minimal balanced expressive intensity decoration", "Decoration Intensity"),
        Entry("Decorative Backgrounds", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "artwork panels texture background", "Decorative Backgrounds"),
        Entry("Use Theme Accent", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "graphic design accent color colour", "Use theme accent|Accent"),
        Entry("Detected Image Accent Colours", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "custom background colour palette swatches", "Use detected colour as primary accent|Custom image theme"),
        Entry("Smart Text Contrast", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "automatic contrast font colour light dark", "Smart Text Contrast"),
        Entry("Design Tokens", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "studio global layout button card text image", "Design Tokens"),
        Entry("Style Pack Export / Drive", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "portable theme art save backup", "Export / Drive"),
        Entry("Style Pack Import", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "portable theme artwork import restore", "Import Pack"),
        Entry("Bottom Bar", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "nav tab dock icons style studio", "Bottom Bar"),
        Entry("Home Order", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "reorder home sections hide studio", "Home Order"),
        Entry("Screen Style", "", "Settings › Appearance", page(SettingsKeys.APPEARANCE), "customize settings screen studio", "Screen ⋮ Style"),
        Entry("Open Visual Canvas Editor", "", "Settings › Launch Screen Studio", page(SettingsKeys.LAUNCH), "launch editor opening splash visual", "Open Visual Canvas Editor"),
        Entry("Choose / Change Background Image", "", "Settings › Launch Screen Studio", page(SettingsKeys.LAUNCH), "launch wallpaper photo", "Choose background image|Change background image"),
        Entry("Edit Launch Title", "", "Settings › Launch Screen Studio", page(SettingsKeys.LAUNCH), "main title launch opening", "Edit title"),
        Entry("Edit Launch Subtitle", "", "Settings › Launch Screen Studio", page(SettingsKeys.LAUNCH), "subtitle launch opening", "Edit subtitle"),
        Entry("Edit Launch Button Label", "", "Settings › Launch Screen Studio", page(SettingsKeys.LAUNCH), "start button label text", "Edit button label"),
        Entry("Reset Launch Screen Design", "", "Settings › Launch Screen Studio", page(SettingsKeys.LAUNCH), "factory default launch reset", "Reset Launch Screen Design"),
        Entry("Save Backup To Files / Device", "", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "zip offline export archive private", "Save Backup To Files / Device"),
        Entry("Share Complete Backup", "", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "zip transfer archive private share", "Share Complete Backup"),
        Entry("Last Backup", "", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "time date backup status", "Last Backup"),
        Entry("What's Included In Complete Export", "", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "inventory backup contents", "What's Included In Complete Export"),
        Entry("Auto-Backup Rides & Engine Off", "", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "backup after every trip key shutoff", "Auto-Backup Rides & Engine Off"),
        Entry("Back Up To Folder Now", "", "Settings › Backup & Restore", page(SettingsKeys.BACKUP), "save chosen directory now", "Back Up To Folder Now"),
        Entry("Previous Releases", "", "Settings › Updates", page(SettingsKeys.UPDATES), "history changelog old versions", "Previous Releases"),
        Entry("Download And Install Update", "", "Settings › Updates", page(SettingsKeys.UPDATES), "install update apk release", "Download And Install|Check For Updates"),
        Entry("What's New", "", "Settings › Updates", page(SettingsKeys.UPDATES), "changes changelog version", "What's New|Previous Releases"),
        Entry("Arrow Status", "", "Settings › Troubleshooting", page(SettingsKeys.TROUBLESHOOTING), "navigation arrow source status", "Arrow Status"),
        Entry("Reload Maps Arrows", "", "Settings › Troubleshooting", page(SettingsKeys.TROUBLESHOOTING), "refresh templates map turn arrows", "Reload Maps Arrows"),
        Entry("View Log", "", "Settings › Troubleshooting", page(SettingsKeys.TROUBLESHOOTING), "debug logs view", "View Log"),
        Entry("Share Log", "", "Settings › Troubleshooting", page(SettingsKeys.TROUBLESHOOTING), "debug report export logs share", "Share Log"),
        Entry("Bluetooth", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "turn on Bluetooth connection", "Bluetooth"),
        Entry("Nearby Devices", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "Bluetooth BLE permissions", "Nearby Devices"),
        Entry("Notification Access", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "listener notification permissions maps calls messages", "Notification Access"),
        Entry("Battery Unrestricted", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "battery optimization Android background", "Battery Unrestricted"),
        Entry("Bike Paired", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "pair scooter setup", "Bike Paired"),
        Entry("Ride Connect Removed", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "remove uninstall Suzuki Ride Connect", "Ride Connect Removed"),
        Entry("Notifications Permission", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "reminders notification allow", "Notifications"),
        Entry("Contacts Permission", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "caller saved names allow", "Contacts"),
        Entry("Location All The Time", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "GPS background access permissions", "Location All The Time"),
        Entry("Wake On Ignition", "", "Settings › Setup Checklist", page(SettingsKeys.CHECKLIST), "companion setup parked battery", "Wake On Ignition"),
        Entry("About & Support", "", "Settings › About & Support", Target.About, "app developer privacy support", "About & Support"),
        Entry("Source Code", "", "Settings › About & Support", Target.About, "github project repository", "Source Code"),
        Entry("Releases", "", "Settings › About & Support", Target.About, "github release versions apk", "Releases"),
        Entry("Download New Region", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "map saved area picker download", "Download New Region"),
        Entry("Download Radius", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "radius km distance area", "Radius"),
        Entry("Custom Area", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "map area bounds selection", "Custom Area"),
        Entry("Route Corridor", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "route buffer map download", "Route"),
        Entry("Region Distance", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "radius route corridor kilometres slider", "Download new region"),
        Entry("2 / 5 / 10 / 25 / 50 km Presets", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "download range distance radius buffer", "Download new region"),
        Entry("Included Map Layers", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "offline light dark 3d buildings places roads bridges", "Included Map Layers"),
        Entry("Wi-Fi Only", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "download wifi mobile data limit", "Wi-Fi Only"),
        Entry("Calculate Download Size", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "estimate size MB storage", "Calculate Download Size"),
        Entry("Import Satellite Imagery", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "MBTiles raster satellite offline", "Import Satellite Imagery"),
        Entry("Downloaded Regions", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "saved maps view coverage rename update map delete download", "Downloaded Regions"),
        Entry("Show Downloaded Coverage", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "areas overlay region boundaries", "Show Downloaded Coverage"),
        Entry("Open Google Maps Offline Areas", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "Google offline download maps", "Open Google Maps Offline Areas"),
        Entry("Clear All Offline Maps", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "delete cache areas imagery", "Clear All Offline Maps"),
        Entry("Pause / Resume / Cancel Map Download", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "download jobs retry", "Pause download|Resume / retry|Download new region"),
        Entry("Offline Behaviour", "", "Settings › Maps & Offline Downloads › Manage Offline Maps", Target.Offline, "automatically switch saved maps offline settings", "Offline settings"),
        Entry("Custom Button Style", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Custom Button Style"),
        Entry("Button Radius", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Button Radius"),
        Entry("Button Padding H", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Button Padding H"),
        Entry("Button Border Width", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Button Border Width"),
        Entry("Button Shadow X", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Button Shadow X"),
        Entry("Button Shadow Y", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Button Shadow Y"),
        Entry("Button Shadow Depth (Z)", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Button Shadow Depth (Z)"),
        Entry("Button Gradient", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Button Gradient"),
        Entry("Button Press Animation", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "none scale bounce lift glow", "Button Press Animation"),
        Entry("Custom Card Style", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Custom Card Style"),
        Entry("Card Radius", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Card Radius"),
        Entry("Card Padding", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Card Padding"),
        Entry("Card Border Width", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Card Border Width"),
        Entry("Card Shadow X", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Card Shadow X"),
        Entry("Card Shadow Y", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Card Shadow Y"),
        Entry("Card Elevation (Z)", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Card Elevation (Z)"),
        Entry("Card Gradient", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Card Gradient"),
        Entry("Uppercase All Labels", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Uppercase All Labels"),
        Entry("Text Shadow Blur", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Text Shadow Blur"),
        Entry("Image / Icon Tile Radius", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Image / Icon Tile Radius"),
        Entry("Reset Tokens", "", "Settings › Appearance › Design Tokens", Target.Studio("tokens"), "", "Reset Tokens"),
        Entry("Bar Style", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "dock pill floating flat", "Bar Style"),
        Entry("Show Text Labels", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Show Text Labels"),
        Entry("Bar Corner Radius", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Bar Corner Radius"),
        Entry("Icon Size", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Icon Size"),
        Entry("Tab Padding V", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Tab Padding V"),
        Entry("Border Width", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Border Width"),
        Entry("Elevation (Z)", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Elevation (Z)"),
        Entry("Bar Background", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Bar Background"),
        Entry("Active Pill Bg", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Active Pill Bg"),
        Entry("Active Icon/Text", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "active selected highlighted cyan tint icon text color", "Active Icon/Text"),
        Entry("Inactive Icon/Text", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "inactive icon label tint", "Inactive Icon/Text"),
        Entry("Reorder Tabs", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Reorder Tabs"),
        Entry("Icon Layers / Archived Styles", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "", "Icon Layers / Archived Styles"),
        Entry("Reset Bottom Bar", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "factory default", "Reset"),
        Entry("Undo / Redo Bottom Bar", "", "Settings › Appearance › Bottom Bar Studio", Target.Studio("bar"), "undo redo layout style", "Bottom Bar Studio"),
        Entry("Screen Background Color", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "background fill", "Background Color"),
        Entry("Screen Text Color", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "foreground text", "Text Color"),
        Entry("Screen Accent / Glow Color", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "accent glow", "Accent / Glow Color"),
        Entry("Screen Padding H", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "horizontal padding", "Padding H"),
        Entry("Screen Padding V", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "vertical padding", "Padding V"),
        Entry("Screen Offset X", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "horizontal movement", "Offset X"),
        Entry("Screen Offset Y", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "vertical movement", "Offset Y"),
        Entry("Screen Z-Index / Elevation", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "screen depth", "Z-Index / Elevation"),
        Entry("Screen Text Effect", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "none shadow glow bold uppercase", "Text Effect"),
        Entry("Screen Entrance Animation", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "none fade slide up scale pop spring", "Entrance Animation"),
        Entry("Reset Screen", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "restore default", "Reset Screen"),
        Entry("Turn On Edit Mode", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "tap drag customize element inspector", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Theme Profiles & Recovery", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "named saved looks undo reset snapshots", "Theme Profiles & Recovery"),
        Entry("Factory Reset All Theme Changes", "", "Settings › Appearance › Screen Style", Target.Studio("screen"), "factory restore reset layout", "Reset All Theme & Layout to Factory"),
        Entry("Save Current Look", "Open the profile library and select a look.", "Settings › Appearance › Theme Profiles & Recovery", Target.Studio("profiles"), "", "Save Current Look"),
        Entry("Recover Previous Look", "Open the profile library and select a look.", "Settings › Appearance › Theme Profiles & Recovery", Target.Studio("profiles"), "", "Recover Previous Look"),
        Entry("Rename Theme Profile", "Open the profile library and select a look.", "Settings › Appearance › Theme Profiles & Recovery", Target.Studio("profiles"), "", "Rename Theme Profile"),
        Entry("Update Theme Profile", "Open the profile library and select a look.", "Settings › Appearance › Theme Profiles & Recovery", Target.Studio("profiles"), "", "Update Theme Profile"),
        Entry("Delete Theme Profile", "Open the profile library and select a look.", "Settings › Appearance › Theme Profiles & Recovery", Target.Studio("profiles"), "", "Delete Theme Profile"),
        Entry("Apply Theme Profile", "Open the profile library and select a look.", "Settings › Appearance › Theme Profiles & Recovery", Target.Studio("profiles"), "", "Apply Theme Profile"),
        Entry("Home: Scooter Card (Hero)", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Scooter Card (Hero)"),
        Entry("Home: Connect Button", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Connect Button"),
        Entry("Home: Bluetooth Warning", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Bluetooth Warning"),
        Entry("Home: Low Fuel Warning", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Low Fuel Warning"),
        Entry("Home: Live Dash Panel", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Live Dash Panel"),
        Entry("Home: Quick Status Chips", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Quick Status Chips"),
        Entry("Home: RoadSense Feed", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "RoadSense Feed"),
        Entry("Home: Music Bar", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Music Bar"),
        Entry("Home: Current Ride Card", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Current Ride Card"),
        Entry("Home: Month Summary Card", "", "Settings › Appearance › Home Order", Target.Studio("home"), "reorder move hide show home", "Month Summary Card"),
        Entry("Reset Home Order", "", "Settings › Appearance › Home Order", Target.Studio("home"), "default layout reset home", "Reset"),
        Entry("System Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "System"),
        Entry("Midnight Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Midnight"),
        Entry("AMOLED Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "AMOLED"),
        Entry("Light Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Light"),
        Entry("Nordic Slate Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Nordic Slate"),
        Entry("Crimson Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Crimson"),
        Entry("Forest Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Forest"),
        Entry("Warm Paper Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Warm Paper"),
        Entry("Neumorphism Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Neumorphism"),
        Entry("Glassmorphism Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Glassmorphism"),
        Entry("Skeuomorphism Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Skeuomorphism"),
        Entry("Polymorphism Colour Mode", "", "Settings › Appearance › Colour Mode", page(SettingsKeys.APPEARANCE), "theme colour color mode", "Polymorphism"),
        Entry("Y2K Futurism Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Y2K Futurism"),
        Entry("K-Design Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "K-Design"),
        Entry("Halftone Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Halftone"),
        Entry("Hyperbloom Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Hyperbloom"),
        Entry("Neo-Swiss Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Neo-Swiss"),
        Entry("Fizz Can Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Fizz Can"),
        Entry("Arcane Crest Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Arcane Crest"),
        Entry("Web-Slinger Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Web-Slinger"),
        Entry("Arc Reactor Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Arc Reactor"),
        Entry("Volt Claw Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Volt Claw"),
        Entry("Turbo Bull Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Turbo Bull"),
        Entry("Flat Pop Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Flat Pop"),
        Entry("Minimal Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Minimal"),
        Entry("Clay 3D Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Clay 3D"),
        Entry("Neubrutalism Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Neubrutalism"),
        Entry("Make It Move Theme", "", "Settings › Appearance › Theme Style", page(SettingsKeys.APPEARANCE), "theme graphic visual artwork", "Make It Move"),
        Entry("Launch Canvas: Add Text", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Add Text", "Open visual canvas editor"),
        Entry("Launch Canvas: Add Button", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Add Button", "Open visual canvas editor"),
        Entry("Launch Canvas: Add Image", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Add Image", "Open visual canvas editor"),
        Entry("Launch Canvas: Delete Element", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Delete Element", "Open visual canvas editor"),
        Entry("Launch Canvas: Edit Element Text", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Edit Element Text", "Open visual canvas editor"),
        Entry("Launch Canvas: Element Font / Import Font", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Element Font / Import Font", "Open visual canvas editor"),
        Entry("Launch Canvas: Element Color", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Element Color", "Open visual canvas editor"),
        Entry("Launch Canvas: Element Size", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Element Size", "Open visual canvas editor"),
        Entry("Launch Canvas: Bold", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Bold", "Open visual canvas editor"),
        Entry("Launch Canvas: Italic", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Italic", "Open visual canvas editor"),
        Entry("Launch Canvas: Shadow", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Shadow", "Open visual canvas editor"),
        Entry("Launch Canvas: Button Background", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Button Background", "Open visual canvas editor"),
        Entry("Launch Canvas: Element Animation", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Element Animation", "Open visual canvas editor"),
        Entry("Launch Canvas: Move Step", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Move Step", "Open visual canvas editor"),
        Entry("Launch Canvas: Relative Position / Align", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Relative Position / Align", "Open visual canvas editor"),
        Entry("Launch Canvas: Nudge Element", "Open the canvas and select an element to edit.", "Settings › Launch Screen Studio › Visual Canvas", page(SettingsKeys.LAUNCH), "launch visual canvas editor Nudge Element", "Open visual canvas editor"),
        Entry("Element Inspector: Lock Element", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Lock Element", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Layer Group", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Layer Group", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Replace Image", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Replace Image", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Free Icon Search", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Free Icon Search", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Restore Original Image", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Restore Original Image", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Align Inside Parent", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Align Inside Parent", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Transparent Background", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Transparent Background", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Background Opacity", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Background Opacity", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Bg Texture Image", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Bg Texture Image", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Clear Bg Img", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Clear Bg Img", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Corner Radius", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Corner Radius", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Border Width", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Border Width", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Border Radius", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Border Radius", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Width", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Width", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Height", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Height", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Padding H", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Padding H", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Padding V", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Padding V", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Position X", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Position X", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Position Y", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Position Y", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Z-Index / Elevation", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Z-Index / Elevation", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Scale", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Scale", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Rotation", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Rotation", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Opacity", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Opacity", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Shadow Spread", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Shadow Spread", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Shadow X", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Shadow X", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Shadow Y", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Shadow Y", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Shadow Blur / Depth (Z)", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Shadow Blur / Depth (Z)", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Gradient Fill", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Gradient Fill", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Font Texture Image", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Font Texture Image", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Clear Font Tex", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Clear Font Tex", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Text Size", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Text Size", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Bold Text", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Bold Text", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Uppercase Text", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Uppercase Text", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Text Effect", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Text Effect", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Hide Element", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Hide Element", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Copy / Paste Style", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Copy / Paste Style", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Layers", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Layers", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Aurora Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Aurora|Accent"),
        Entry("Cobalt Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Cobalt|Accent"),
        Entry("Super Chrome Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Super Chrome|Accent"),
        Entry("Ember Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Ember|Accent"),
        Entry("Viridian Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Viridian|Accent"),
        Entry("Ultraviolet Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Ultraviolet|Accent"),
        Entry("Solar Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Solar|Accent"),
        Entry("Glacier Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Glacier|Accent"),
        Entry("Sakura Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Sakura|Accent"),
        Entry("Graphite Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Graphite|Accent"),
        Entry("Wallpaper Accent", "Accent colour preset", "Settings › Appearance › Accent", page(SettingsKeys.APPEARANCE), "color colour accent palette", "Wallpaper|Accent"),
        Entry("Theme font Typeface", "Choose font style, then select this typeface", "Settings › Appearance › Typography", page(SettingsKeys.APPEARANCE), "font style typeface Theme font", "Font style"),
        Entry("System Typeface", "Choose font style, then select this typeface", "Settings › Appearance › Typography", page(SettingsKeys.APPEARANCE), "font style typeface System", "Font style"),
        Entry("Rounded Typeface", "Choose font style, then select this typeface", "Settings › Appearance › Typography", page(SettingsKeys.APPEARANCE), "font style typeface Rounded", "Font style"),
        Entry("Serif Typeface", "Choose font style, then select this typeface", "Settings › Appearance › Typography", page(SettingsKeys.APPEARANCE), "font style typeface Serif", "Font style"),
        Entry("Monospace Typeface", "Choose font style, then select this typeface", "Settings › Appearance › Typography", page(SettingsKeys.APPEARANCE), "font style typeface Monospace", "Font style"),
        Entry("Condensed Typeface", "Choose font style, then select this typeface", "Settings › Appearance › Typography", page(SettingsKeys.APPEARANCE), "font style typeface Condensed", "Font style"),
        Entry("Imported font Typeface", "Choose font style, then select this typeface", "Settings › Appearance › Typography", page(SettingsKeys.APPEARANCE), "font style typeface Imported font", "Font style"),
        Entry("Remind Me Early", "Distance before a maintenance reminder is due", "Bike › Service", Target.Bike(BIKE_SERVICE), "maintenance km early notification"),
        Entry("Add Maintenance Reminder", "Open the maintenance reminder controls", "Bike › Service", Target.Bike(BIKE_SERVICE), "service oil gear belt reminder", "Add Reminder"),
        Entry("Fake Alerts", "Simulator only: test calls and messages", "Settings › Fake Alerts", page(SettingsKeys.FAKE_ALERTS), "sim test messages calls"),
        Entry("Element Inspector: Background Color", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Background Color", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Border Color", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Border Color", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Shadow Color", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Shadow Color", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Element Inspector: Text Color", "Open Screen Style, enable Edit Mode, then select an eligible element.", "Settings › Appearance › Edit Mode › Element Inspector", Target.Studio("screen"), "studio edit mode element panel Text Color", "Turn On Edit Mode|Exit Edit Mode"),
        Entry("Reset Learned Range", "Reset learned fuel estimates", "Bike › Fuel", Target.Bike(BIKE_FUEL), "fuel reset mileage"),
        Entry("Delete All Fuel Data", "Review deletion control", "Bike › Fuel", Target.Bike(BIKE_FUEL), "fuel clear delete"),
        Entry("Skip Short Rides", "Do not save short rides", "Trips", Target.Trips, "skip short trips"),
        Entry("Clean Up 0 m Parked Rides", "Review cleanup control", "Trips", Target.Trips, "ghost gps jitter"),
    )

    val entries: List<Entry> = (originalEntries.map { e -> e.copy(anchor = anchors[e.title] ?: e.anchor) } + detailedEntries)
        .distinctBy { it.title.lowercase(java.util.Locale.ROOT) to it.target }

    private data class Indexed(val entry: Entry, val title: List<String>, val all: List<String>, val normalizedTitle: String)
    private val indexed by lazy { entries.map { e ->
        val title = words(e.title)
        Indexed(e, title, title + words(e.detail) + words(e.words) + words(e.path) + words(e.anchor), title.joinToString(" "))
    } }

    /** All matching words must match; exact and title-prefix matches come first. */
    fun search(query: String): List<Entry> {
        val wanted = words(query)
        if (wanted.isEmpty()) return emptyList()
        val phrase = wanted.joinToString(" ")
        return indexed.mapNotNull { i ->
            if (!wanted.all { w -> i.all.any { it.startsWith(w) } }) return@mapNotNull null
            val inTitle = wanted.count { w -> i.title.any { it.startsWith(w) } }
            val score = (if (i.normalizedTitle == phrase) 1000 else if (i.normalizedTitle.startsWith(phrase)) 100 else 0) + inTitle * 10
            i.entry to score
        }.sortedByDescending { it.second }.map { it.first }
    }

    private val separators = Regex("[^a-z0-9°]+")
    private fun words(s: String): List<String> =
        s.lowercase(java.util.Locale.ROOT).split(separators).filter { it.isNotBlank() }
}
/** Settings page keys, shared with [SettingsScreen]. */
object SettingsKeys {
    const val MENU = "menu"
    const val RIDER = "rider"
    const val DASH = "dash"
    const val MAPS = "maps"
    const val CALLS = "calls"
    const val MESSAGES = "messages"
    const val APPEARANCE = "appearance"
    const val UPDATES = "updates"
    const val BACKUP = "backup"
    const val TROUBLESHOOTING = "troubleshooting"
    const val LAUNCH = "launch_screen"
    const val CHECKLIST = "checklist"
    const val FAKE_ALERTS = "fake_alerts"
}
