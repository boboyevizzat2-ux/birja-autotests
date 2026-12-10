package uz.ebirja.base;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;

import java.io.File;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/** Brauzerni ochish va yopish uchun umumiy qism. */
public abstract class BaseTest {
    // birja vaqti: kompyuter soat mintaqasi boshqacha bo'lsa ham savdo va bitim vaqtlari Toshkent bo'yicha hisoblanadi
    static { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Tashkent")); }

    // har bir log qatori oldiga vaqt (HH:mm:ss) qo'yiladi: qaysi qadam qancha vaqt olgani logdan ko'rinadi
    static {
        java.io.PrintStream asl = System.out;
        if (!(asl instanceof VaqtliChiqish)) System.setOut(new VaqtliChiqish(asl));
    }

    static final class VaqtliChiqish extends java.io.PrintStream {
        private final java.time.format.DateTimeFormatter f = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss");
        VaqtliChiqish(java.io.PrintStream asl) { super(asl, true); }
        @Override public void println(String x) { super.println("[" + java.time.LocalTime.now().format(f) + "] " + x); }
        @Override public void println(Object x) { println(String.valueOf(x)); }
    }

    protected WebDriver driver;

    /** Brauzer sozlamalari: E-IMZO ruxsatlari eslab qolinadi. */
    public static ChromeOptions chromeOptions() { return chromeOptions("chrome-profile"); }

    public static ChromeOptions chromeOptions(String profileDir) {
        ChromeOptions o = new ChromeOptions();
        if (Boolean.getBoolean("headless")) {
            o.addArguments("--headless=new");
        }
        if (Boolean.getBoolean("headless")) o.addArguments("--window-size=1600,1000");
        else o.addArguments("--start-maximized"); // ekranda butun oynada ochiladi
        // "Chrome avtomatlashtirilgan dastur boshqaruvida" sariq qatori joy egallamasin
        o.setExperimentalOption("excludeSwitches", java.util.List.of("enable-automation"));
        // Doimiy profil: E-IMZO va boshqa ruxsatlar bir marta berilsa, eslab qolinadi
        String profile = new File(profileDir).getAbsolutePath();
        o.addArguments("--user-data-dir=" + profile);
        // Saytga kompyuterdagi E-IMZO dasturiga (localhost) so'rovsiz ulanishga ruxsat
        o.addArguments("--disable-features=LocalNetworkAccessChecks,LocalNetworkAccessChecksWebSockets,BlockInsecurePrivateNetworkRequests,PrivateNetworkAccessSendPreflights");
        // "Доступ к другим приложениям и сервисам на этом устройстве" so'rovi chiqmasligi uchun
        // E-IMZO ruxsatini profil sozlamalariga doimiy yozib qo'yamiz ("Разрешить" bosilgandek)
        Map<String, Object> allow = new HashMap<>();
        for (String s : saytlar()) {
            String origin = s + ":443,*";
            allow.put(origin, Map.of("setting", 1));
        }
        Map<String, Object> prefs = new HashMap<>();
        for (String type : new String[]{"local_network_access", "local_network", "loopback_network"}) {
            prefs.put("profile.content_settings.exceptions." + type, allow);
        }
        // ketma-ket bir nechta fayl yuklash (shartnoma + to'lov cheki) so'rovsiz ruxsat etiladi
        prefs.put("profile.default_content_setting_values.automatic_downloads", 1);
        o.setExperimentalOption("prefs", prefs);
        return o;
    }

    /**
     * Chrome-ni ochadi.
     * Brauzerni ko'rsatmasdan (orqa fonda) ishga tushirish uchun: mvn test -Dheadless=true
     */
    /** Treyder va admin saytlari (login.properties: trader.url, admin.url) - E-IMZO ruxsatlari shular uchun beriladi. */
    public static String[] saytlar() {
        return new String[]{origin(uz.ebirja.config.Config.traderUrl()), origin(uz.ebirja.config.Config.adminUrl())};
    }

    private static String origin(String url) {
        java.net.URI u = java.net.URI.create(url.trim());
        return u.getScheme() + "://" + u.getHost();
    }

    /** Saytlarga kompyuterdagi E-IMZO dasturiga ulanish ruxsatini oldindan beradi. */
    public static void grantEimzo(ChromeDriver d, String... origins) {
        for (String origin : origins) {
            for (String perm : new String[]{"localNetworkAccess", "localNetwork", "loopbackNetwork"}) {
                try {
                    d.executeCdpCommand("Browser.grantPermissions",
                            java.util.Map.of("permissions", java.util.List.of(perm), "origin", origin));
                    System.out.println("E-IMZO ruxsati berildi: " + perm + " -> " + origin);
                } catch (Exception ignore) {
                    // bu Chrome versiyasida bunday ruxsat nomi yo'q
                }
            }
        }
    }

    protected WebDriver openBrowser() {
        ChromeDriver cd = new BirjaDriver(chromeOptions()); // 502/503/504 da 10 s kutib qayta ochadi
        grantEimzo(cd, saytlar());
        driver = cd;
        driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(60));
        return driver;
    }

    /**
     * DOIMIY SESSIYALAR (tezlik uchun): har bir foydalanuvchi (trader1, trader2, admin1, admin2) uchun
     * alohida brauzer (o'z profili bilan), kirish run davomida BIR MARTA. Run oxirida hammasi yopiladi.
     */
    private static final java.util.Map<String, WebDriver> SESSIYALAR = new java.util.LinkedHashMap<>();

    protected WebDriver kim(String who) {
        WebDriver d = SESSIYALAR.get(who);
        if (d == null) {
            // rol -> haqiqiy akkaunt: masalan rol.trader1=trader2 (sotuvchi rolida Dilshod), rol.trader2=trader1 (xaridor rolida Zarnigor)
            String akk = uz.ebirja.config.Config.getOr("rol." + who, who);
            if (!akk.equals(who)) System.out.println("ROL: " + who + " -> " + akk + " akkaunti");
            ChromeOptions o = chromeOptions("chrome-profile-" + akk); // har bir akkauntga alohida profil
            ChromeDriver cd = new BirjaDriver(o); // 502/503/504 da 10 s kutib qayta ochadi
            grantEimzo(cd, saytlar());
            cd.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(60));
            d = cd;
            boolean trader = who.startsWith("trader");
            try {
                uz.ebirja.base.Ui.loginByKey(d, trader ? uz.ebirja.config.Config.traderUrl() : uz.ebirja.config.Config.adminUrl(),
                        uz.ebirja.config.Config.get(akk + ".login"), trader);
            } catch (RuntimeException e) {
                try { cd.quit(); } catch (Exception ignore) {} // kirmagan brauzer keyingi testga o'tib ketmasin
                throw e;
            }
            SESSIYALAR.put(who, d); // faqat kirish muvaffaqiyatli bo'lsa
        }
        driver = d;
        return d;
    }

    @org.testng.annotations.AfterSuite(alwaysRun = true)
    public void hammaSessiyalarniYopish() {
        for (WebDriver d : SESSIYALAR.values()) try { d.quit(); } catch (Exception ignore) {}
        SESSIYALAR.clear();
    }

    /** Oddiy brauzerni yopadi; doimiy sessiya bo'lsa yopmaydi (keyingi test ishlatadi). */
    protected void closeBrowser() {
        if (driver != null) {
            if (!SESSIYALAR.containsValue(driver)) driver.quit();
            driver = null;
        }
    }
}
