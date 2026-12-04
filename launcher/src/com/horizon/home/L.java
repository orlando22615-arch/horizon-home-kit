package com.horizon.home;

import android.content.Context;

import java.util.HashMap;
import java.util.Locale;

/**
 * Dutch texts, on every screen (TV, car and phone). Dutch is the default; Settings > Language switches
 * to English. A known English text is swapped for its Dutch version; unknown texts pass through unchanged.
 */
public final class L {
    private L() {}

    private static final HashMap<String, String> NL = new HashMap<>();
    private static void p(String en, String nl) { NL.put(en, nl); }

    static {
        // Home screen
        p("Streaming services", "Streamingdiensten");
        p("on Nuvio", "via Nuvio");
        p("On Nuvio", "Via Nuvio");
        p("Continue watching", "Verder kijken");
        p("Continue", "Verder");
        p("All apps", "Alle apps");
        p("Movie", "Film");
        p("Series", "Serie");
        p("Streaming on Nuvio", "Streamen via Nuvio");
        p("Top 10 movies · Popular series · New releases", "Top 10 films · Populaire series · Nieuw");
        p("TV Guide", "Tv-gids");
        p("Live TV guide", "Live tv-gids");
        p("Live TV", "Live tv");
                p("Play in Nuvio", "Afspelen in Nuvio");
        p("Top 10 Movies", "Top 10 films");
        p("Popular Series", "Populaire series");
        p("Popular Movies", "Populaire films");
        p("New Series", "Nieuwe series");
        p("New Movies", "Nieuwe films");
        p("Top Rated", "Best beoordeeld");
        p("Top Movies", "Topfilms");
        p("Top Series", "Topseries");
        p("Settings", "Instellingen");
        p("Customise Home", "Startscherm aanpassen");
        p("Memory", "Geheugen");
        // App menus
        p("Unpin from Home", "Losmaken van startscherm");
        p("Pin to Home", "Vastzetten op startscherm");
        p("Hide from Home", "Verbergen op startscherm");
        p("Hide", "Verbergen");
        p("App info", "App-info");
        p("Watch", "Kijken");
        p("Play", "Spelen");
        p("Listen", "Luisteren");
        p("Tools", "Hulpmiddelen");
        p("Everything else", "Overige");
        p("Move to Watch", "Verplaatsen naar Kijken");
        p("Move to Play", "Verplaatsen naar Spelen");
        p("Move to Listen", "Verplaatsen naar Luisteren");
        p("Move to Tools", "Verplaatsen naar Hulpmiddelen");
        p("Google Maps is not installed on this device", "Google Maps staat niet op dit apparaat");
        p("Nuvio is not installed on this device", "Nuvio staat niet op dit apparaat");
        // Settings
        p("Ad-free by design · no tracking · your XGIMI home", "Zonder reclame · zonder tracking · jouw startscherm in de auto");
        p("ARTWORK", "ILLUSTRATIES");
        p("Change title every", "Wissel titel elke");
        p("8 seconds", "8 seconden");
        p("12 seconds", "12 seconden");
        p("20 seconds", "20 seconden");
        p("30 seconds", "30 seconden");
        p("1 minute", "1 minuut");
        p("3 minutes", "3 minuten");
        p("5 minutes", "5 minuten");
        p("10 minutes", "10 minuten");
        p("20 minutes", "20 minuten");
        p("Never", "Nooit");
        p("Fill in from other apps", "Aanvullen uit andere apps");
        p("If Nuvio shares only a few titles, add rows from YouTube, Prime Video and others",
                "Als Nuvio maar een paar titels deelt, rijen toevoegen uit YouTube, Prime Video en andere");
        // TV (Shield / projector)
        p("Power button", "Aan/uit-knop");
        p("Quick standby", "Snelle stand-by");
        p("Full shutdown · logo on every start", "Volledig uit · logo bij elke start");
        p("Switch Power Off to quick standby?", "Aan/uit-knop terug naar snelle stand-by?");
        p("Make Power Off a full shutdown?", "Aan/uit-knop volledig laten uitschakelen?");
        p("Turning on takes about 2 seconds. The XGIMI logo only plays after a full start (XGIMI does one on every 15th power-off).",
                "Aanzetten duurt dan ongeveer 2 seconden. Het opstartlogo verschijnt alleen na een volledige start.");
        p("Every Power Off uses XGIMI's own shutdown (cover closes). The XGIMI logo plays each time, but starting takes about 30–40 seconds.",
                "Elke keer uitzetten wordt een volledige uitschakeling. Het logo verschijnt dan steeds, maar opstarten duurt 30 tot 40 seconden.");
        p("Google TV recommendations", "Aanbevelingen van Google TV");
        p("Turn off Google TV recommendations?", "Aanbevelingen van Google TV uitzetten?");
        p("Turn Google TV recommendations back on?", "Aanbevelingen van Google TV weer aanzetten?");
        p("A background service only Google's home screen uses. Off saves memory.", "Een achtergronddienst die alleen het startscherm van Google gebruikt. Uit scheelt geheugen.");
        p("Home screen", "Startscherm");
        p("Go back to the Google TV home screen?", "Terug naar het startscherm van Google TV?");
        p("Make Horizon your home screen?", "Horizon je startscherm maken?");
        p("Switches Google's home off (it stays installed) and makes the Home button open Horizon.",
                "Zet het startscherm van Google uit (het blijft geïnstalleerd) en laat de Home-knop Horizon openen.");
        p("Turns Google's home and its recommendations back on and makes it the home screen. Horizon stays installed: open it from your apps any time to switch back.",
                "Zet het startscherm van Google en de aanbevelingen weer aan. Horizon blijft geïnstalleerd: open het vanuit je apps om terug te wisselen.");
        p("Horizon · Home button not linked yet · select to fix", "Horizon · Home-knop nog niet gekoppeld · kies om te herstellen");
        p("Allow the network debugging prompt on screen, then try again", "Sta de melding over netwerkfoutopsporing op het scherm toe en probeer opnieuw");
        p("Couldn't reach the projector's debugging port. Turn on network debugging in Developer options.",
                "Kon het apparaat niet bereiken. Zet netwerkfoutopsporing aan bij Opties voor ontwikkelaars.");
        p("Ad-free by design · no tracking · your home screen", "Zonder reclame · zonder tracking · jouw startscherm");
        p("Channels with a full TV guide · live and catch-up", "Zenders met volledige tv-gids · live en terugkijken");
        p("Language", "Taal");
        p("XGIMI Wall videos, starting on Mars Base", "Wandvideo's, beginnend bij Mars Base");
        p("Active", "Actief");
        p("Blocked", "Geblokkeerd");
        p("Lookups", "Verzoeken");
        p("This week", "Deze week");
        p("Using the most", "Gebruikt het meest");
        p("Clear all", "Alles wissen");
        p("Closing background apps…", "Achtergrond-apps sluiten…");
        p("Nothing more to free right now", "Niets meer om vrij te maken");
        p("Ad blocking off", "Advertentieblokkering uit");
        p("Ad and tracker blocking is off.", "Advertenties en trackers worden niet geblokkeerd.");
        p("No ads · No tracking", "Geen reclame · geen tracking");
        p("Most blocked · 24 h", "Meest geblokkeerd · 24 u");
        p("Loading today's numbers…", "Cijfers van vandaag laden…");
        p("Add your NextDNS API key to see what's being blocked.", "Vul je NextDNS API-sleutel in om te zien wat er geblokkeerd wordt.");
        p("OK closes background apps you aren't using · grey = Android itself", "OK sluit achtergrond-apps die je niet gebruikt · grijs = Android zelf");
        p("Permission was declined. Open this again to get the prompt back.", "Toestemming geweigerd. Open dit opnieuw om de vraag terug te krijgen.");
        p("Every lookup your projector makes is encrypted and filtered before it leaves the house. Ads and trackers never get an answer.",
                "Elk verzoek van je apparaat wordt versleuteld en gefilterd voordat het het huis verlaat. Advertenties en trackers krijgen geen antwoord.");
        p("Network debugging is off on the projector, so per-app memory can't be read. Turn it on in Developer options to see it here.",
                "Netwerkfoutopsporing staat uit, dus het geheugen per app is niet te lezen. Zet het aan bij Opties voor ontwikkelaars om het hier te zien.");
        p("Version", "Versie");
        p("hidden", "verborgen");
        p("LOOK", "UITERLIJK");
        p("Screen edge margin", "Marge langs de rand");
        p("Small", "Klein");
        p("Medium", "Middel");
        p("Large", "Groot");
        p("Extra large", "Extra groot");
        p("Theme", "Thema");
        p("Colours from artwork", "Kleuren uit de illustratie");
        p("The accent glows in the colours of what's on screen", "De accentkleur volgt de kleuren van wat in beeld is");
        p("Weather", "Weer");
        p("Temperature next to the clock (Open-Meteo, no account)", "Temperatuur bij de klok (Open-Meteo, geen account)");
        p("PROJECTOR CHANGES", "APPARAAT");
        p("Ad & tracker blocking", "Advertenties en trackers blokkeren");
        p("Animation speed", "Animatiesnelheid");
        p("Fast (0.5×)", "Snel (0,5×)");
        p("Normal", "Normaal");
        p("Back to normal animation speed?", "Terug naar normale animatiesnelheid?");
        p("Use fast animations?", "Snelle animaties gebruiken?");
        p("Changes how quickly menus and screens animate in every app.", "Bepaalt hoe snel menu's en schermen bewegen in alle apps.");
        p("Turn off ad & tracker blocking?", "Blokkeren van advertenties en trackers uitzetten?");
        p("Turn ad & tracker blocking back on?", "Blokkeren van advertenties en trackers weer aanzetten?");
        p("LIVE TV", "LIVE TV");
        p("Open TV guide", "Tv-gids openen");
        p("Channels and listings from your Live TV addon", "Zenders en programma's uit je Live TV-addon");
        p("Install Live TV in Nuvio", "Live TV in Nuvio installeren");
        p("Adds the addon with the TV GUIDE link to the Nuvio profile in use", "Voegt de addon met de tv-gidslink toe aan het Nuvio-profiel dat in gebruik is");
        p("GENERAL", "ALGEMEEN");
        p("Ambient mode after", "Sfeerscherm na");
        p("Show greeting", "Begroeting tonen");
        p("Your name", "Je naam");
        p("Open Horizon", "Horizon openen");
        p("The Horizon home screen, as an app", "Het Horizon-startscherm als app");
        p("Show hidden apps again", "Verborgen apps weer tonen");
        p("Projector settings", "Instellingen van het apparaat");
        p("Picture, keystone, 3D, sound", "Scherm, geluid, netwerk en meer");
        p("About", "Over");
        p("Scenes", "Scènes");
        p("Artwork", "Illustraties");
        p("Full-screen artwork of what you're watching", "Illustratie van wat je kijkt over het hele scherm");
        p("On", "Aan");
        p("Off", "Uit");
        p("Nuvio connection", "Verbinding met Nuvio");
        p("Checking…", "Controleren…");
        p("Needs permission to read TV home rows. Select to allow.", "Heeft toestemming nodig om de rijen van Nuvio te lezen. Tik om toe te staan.");
        p("No titles from Nuvio yet. In Nuvio's settings, switch on the Android TV home screen rows and Continue Watching.",
                "Nog geen titels van Nuvio. Zet in de instellingen van Nuvio de rijen voor het startscherm en Continue Watching aan.");
        p("Name for the greeting", "Naam voor de begroeting");
        p("Save", "Opslaan");
        p("Cancel", "Annuleren");
        p("Yes", "Ja");
        p("Working…", "Bezig…");
        p("Done", "Klaar");
        p("All apps are back on Home", "Alle apps staan weer op het startscherm");
        p("On \u00b7 NextDNS", "Aan \u00b7 NextDNS");
        p("The projector goes back to its normal DNS. Ads and trackers will load again.", "Het apparaat gaat terug naar de gewone DNS. Advertenties en trackers laden weer.");
        p("Lookups are encrypted and filtered by your NextDNS profile again.", "DNS-verzoeken gaan weer versleuteld en gefilterd via je NextDNS-profiel.");
        p("Allow the network debugging prompt on screen, then try again", "Sta de melding over netwerkfoutopsporing toe en probeer het opnieuw");
        p("Not copied to the projector yet", "Nog niet naar het apparaat gekopieerd");
    }

    private static final HashMap<String, String> EN = new HashMap<>();
    private static void e(String nl, String en) { EN.put(nl, en); }

    static {
        // Car texts written in Dutch, for "Language: English"
        e("Zenders", "Channels");
        e("Kopiëren", "Copy");
        e("Sluiten", "Close");
        e("Gekopieerd, plak het in de chat", "Copied, paste it in the chat");
        e("Terugkijken testen", "Test catch-up");
        e("Zender niet gevonden", "Channel not found");
        e("Terugkijken lukt niet bij deze zender", "Catch-up doesn't play for this channel");
        e("Wifi niet verbonden \u00b7 tik", "Wi-Fi not connected \u00b7 tap");
        e("Terugkijken", "Catch-up");
        e("Terugkijken kan niet bij deze zender", "Catch-up isn't available for this channel");
        e("varianten", "variants");
        e("Rijrichting boven", "Driving direction up");
        e("Rijrichting boven \u00b7 de kaart draait mee zodra je rijdt", "Driving direction up \u00b7 the map turns once you drive");
        e("Noorden boven", "North up");
        e("Zet \u201cHorizon terugknop\u201d aan bij Toegankelijkheid (Instellingen > AUTO)", "Turn on \u201cHorizon terugknop\u201d in Accessibility (Settings > AUTO)");
        e("\u25cf  Flitsmeister \u00b7 tik om te openen", "\u25cf  Flitsmeister \u00b7 tap to open");
        e("\u25cf  Flitsmeister actief", "\u25cf  Flitsmeister active");
        e("\u25cb  Flitsmeister wordt gestart\u2026", "\u25cb  Starting Flitsmeister\u2026");
        e("\u25cb  Flitsmeister staat uit \u00b7 tik om te starten", "\u25cb  Flitsmeister is off \u00b7 tap to start");
        e("\u27a4  Navigeer naar\u2026", "\u27a4  Navigate to\u2026");
        e("Adres, plaats of bedrijf", "Address, town or business");
        e("Navigeer naar", "Navigate to");
        e("Zoeken", "Search");
        e("Annuleren", "Cancel");
        e("Zoeken\u2026", "Searching\u2026");
        e("Zoeken lukt niet, geen internet?", "Search failed, no internet?");
        e("Niets gevonden voor \u201c", "Nothing found for \u201c");
        e("Kies de bestemming", "Choose the destination");
        e("Route tekenen lukt nu niet; Google Maps navigeert wel", "Can't draw the route right now; Google Maps is still navigating");
        e("Bestemming bereikt", "Destination reached");
        e("Buiten ", "Outside ");
        e("Navigeren in Google Maps", "Navigate in Google Maps");
        e("Andere bestemming", "Other destination");
        e("Route wissen", "Clear route");
        e("+  Toevoegen", "+  Add");
        e("Streamingdienst toevoegen", "Add a streaming service");
        e("  (terugzetten)", "  (restore)");
        e("\u25c0  Naar links", "\u25c0  Move left");
        e("Naar rechts  \u25b6", "Move right  \u25b6");
        e("Helemaal vooraan", "Move to the front");
        e("Helemaal achteraan", "Move to the end");
        e("Weghalen uit deze rij", "Remove from this row");
        e("Losmaken van startscherm", "Unpin from Home");
        e("Vastzetten op startscherm", "Pin to Home");
        e("Verbergen op startscherm", "Hide from Home");
        e("App-info", "App info");
        e("km/u", "km/h");
        e("Google Maps", "Google Maps");
        e("Taal", "Language");
        e("Knoppen verborgen tot je Horizon weer opent", "Buttons hidden until you open Horizon again");
        e("Knoppen Terug, Home en Recente apps", "Back, Home and Recent apps buttons");
        e("Aan \u00b7 de knoppen bovenin Horizon werken", "On \u00b7 the buttons at the top of Horizon work");
        e("Uit \u00b7 tik en zet \"Horizon terugknop\" aan bij Toegankelijkheid", "Off \u00b7 tap and turn on \"Horizon terugknop\" in Accessibility");
        e("Knoppenbalk boven andere apps", "Button bar over other apps");
        e("Aan \u00b7 terug, home, recente apps, media en volume", "On \u00b7 back, home, recent apps, media and volume");
        e("Aan", "On");
        e("Uit", "Off");
        e("Startscherm-app", "Home screen app");
        e("Startscherm van de auto \u00b7 tik om te wisselen", "The car's home screen \u00b7 tap to change");
        e("Films openen in", "Open films in");
        e("Achtergrond", "Background");
        e("Navigatie-aanwijzingen", "Navigation directions");
        e("Aan \u00b7 volgende afslag van Google Maps op de kaart", "On \u00b7 Google Maps' next turn on the map");
        e("Uit \u00b7 tik en sta meldingstoegang toe voor Horizon", "Off \u00b7 tap and allow notification access for Horizon");
        e("Flitsmeister automatisch starten", "Start Flitsmeister automatically");
        e("Start Flitsmeister op de achtergrond als Horizon opstart en het nog niet draait", "Starts Flitsmeister in the background when Horizon starts and it isn't running");
        e("Flitsmeister op de achtergrond houden", "Keep Flitsmeister in the background");
        e("Tik \u00b7 zet bij Batterij \u201cNiet beperkt\u201d en sta Autostart toe", "Tap \u00b7 set Battery to \u201cUnrestricted\u201d and allow Autostart");
        e("Kaartweergave", "Map view");
        e("Satelliet (Esri) \u00b7 tik om te wisselen", "Satellite (Esri) \u00b7 tap to change");
        e("Stratenkaart (nacht) \u00b7 tik om te wisselen", "Street map (night) \u00b7 tap to change");
        e("Navigatiekaart (nacht)", "Navigation map (night)");
        e("Kunstwerk en thema", "Artwork and theme");
        e("Eigen foto kiezen\u2026", "Choose your own photo\u2026");
        e("Eigen foto", "Your own photo");
        e("Effen zwart", "Plain black");
        e("Automatisch", "Automatic");
        e("Geen Nuvio-app gevonden", "No Nuvio app found");
        e("English \u00b7 tik om te wisselen", "English \u00b7 tap to change");
        e("Nederlands \u00b7 tik om te wisselen", "Nederlands \u00b7 tap to change");
    }

    private static Boolean car;

    static boolean car(Context c) {
        if (car == null) car = !V.isTv(c);
        return car;
    }

    /** The Dutch version of s on a car screen, otherwise s itself. */
    public static String t(Context c, String s) {
        if (s == null || c == null) return s;
        if (english(c)) {
            String en = EN.get(s);
            return en != null ? en : s;
        }
        String nl = NL.get(s);
        return nl != null ? nl : s;
    }

    /** Horizon > Settings > AUTO > Language: Dutch (default) or English. */
    static boolean english(Context c) {
        return "en".equals(U.prefs(c).getString("ui_lang", "nl"));
    }

    public static CharSequence t(Context c, CharSequence s) {
        return s instanceof String ? t(c, (String) s) : s;
    }

    public static String[] t(Context c, String[] a) {
        if (a == null) return a;
        String[] r = new String[a.length];
        for (int i = 0; i < a.length; i++) r[i] = t(c, a[i]);
        return r;
    }

    /** Dates on the car screen are Dutch; on a TV the system language. */
    public static Locale locale(Context c) {
        return english(c) ? Locale.UK : new Locale("nl", "NL");
    }
}
