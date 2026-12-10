package uz.ebirja.tests;

import org.openqa.selenium.*;
import org.testng.Assert;
import org.testng.annotations.Test;
import uz.ebirja.config.Config;
import uz.ebirja.pages.KontraktForma;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

import static uz.ebirja.base.Ui.*;

/**
 * KONTRAKT LIMITI ("Sotuvchilar guruhi limitlari"): bitta xaridor bitta savdo sessiyasida sotuvchilar guruhining
 * kontraktlaridan jami N tonnadan ortiq ololmaydi (createdState = 4, "Limitdan oshib ketdi").
 *
 * Rollar:
 *   Izzatillo (admin2, ADMIN)       — limit yaratadi / o'chiradi, savdo vaqtini ochadi, "Ishlatilgan miqdor"ni tekshiradi;
 *   admin1 (moderator)              — kontraktlarni 3 rolda tasdiqlaydi;
 *   Zarnigor (trader1 akkaunti)     — NEXTGEN nomidan 2 ta kontrakt (o'lchov birligi tonna, 1 lot = 1 tn) — "trader2" rolida;
 *   Dilshod (trader2 akkaunti)      — mijozlari nomidan taklif beradi — "trader1" rolida.
 * Limit: "Sotuvchilar" qamrovi = NEXTGEN 311927414, mahsulot Винфос (barcha markalar), oddiy lotlar 10 tonna.
 *
 * Bosqichlar: tozalash -> forma salbiy -> limit yaratish -> kontraktlar -> savdo -> ijobiy takliflar ->
 *             salbiy takliflar -> "Ishlatilgan miqdor" -> sotuvchi tarixi -> limitni o'chirish (keyin cheklov yo'q).
 *
 * Ishga tushirish: run-kontrakt-limit.bat  yoki  mvn test -Dsuite=kontrakt-limit.xml
 * Sozlamalar (-D...): kl.product, kl.sellerStir, kl.limit, kl.xaridorlar (3 ta STIR), kl.vaqtlar (oldin yuborilgan
 * kontraktlar "dd/MM/yyyy | HH:mm:ss,..."), kl.qoldir=true (limit oxirida o'chirilmaydi).
 */
public class KontraktLimitTest extends RegAsos {
    static {
        // Zarnigor sotadi, Dilshod oladi (RegAsos'da "trader2" = sotuvchi, "trader1" = xaridor)
        if (System.getProperty("rol.trader2") == null) System.setProperty("rol.trader2", "trader1");
        if (System.getProperty("rol.trader1") == null) System.setProperty("rol.trader1", "trader2");
        if (System.getProperty("auction.sellerClient") == null) System.setProperty("auction.sellerClient", "NEXTGEN");
    }

    static final String MAHSULOT = Config.getOr("kl.product", "Винфос");
    static final String SOTUVCHI = Config.getOr("kl.sellerStir", "311927414");    // NEXTGEN CATERING MCHJ
    static final String LIMIT_TN = Config.getOr("kl.limit", "10");
    static final String LOT = Config.getOr("kl.lots", "50");                       // har kontraktdan savdoga
    static final int SAVDO_DAQ = Integer.parseInt(Config.getOr("kl.savdoMinutes", "12"));
    static final String URL = "/uz/moderationv2/listing/seller-group-limits";
    static final String NOM_BOSHI = "Avtotest kontrakt limiti";
    // Dilshodning mijozlari: A = TESTIVEST, B = QADIM SHOSH, C = SHOFIRKON AGRO EXPORT
    static final String[] XARIDOR = Config.getOr("kl.xaridorlar", "313141918,312470335,303749623").split(",");
    static final String A = XARIDOR[0].trim(), B = XARIDOR[1].trim(), C = XARIDOR[2].trim();

    String limitNomi, limitUrl;
    /** Har bir xaridor bo'yicha kutilgan son: [qabul, rad]. */
    final Map<String, int[]> kutilganSon = new LinkedHashMap<>();
    int kutilganLimitRad = 0;
    final List<String> pulsiz = new ArrayList<>();

    // ====================================================================== limit formasi (Izzatillo)
    void formaOch() {
        kim("admin2");
        driver.get(Config.adminUrl() + URL + "/create");
        Assert.assertNotNull(waitFor(() -> visible(driver, By.name("name")), 30), "'Limit qo'shish' formasi ochilmadi");
        sleep(1000);
    }

    void yoz(By by, String v) {
        WebElement e = waitFor(() -> visible(driver, by), 8);
        Assert.assertNotNull(e, "Maydon yo'q: " + by);
        js().executeScript("arguments[0].scrollIntoView({block:'center'}); arguments[0].focus();", e);
        e.sendKeys(Keys.CONTROL + "a");
        e.sendKeys(Keys.DELETE);
        if (!v.isEmpty()) e.sendKeys(v);
    }

    String qiymat(By by) {
        WebElement e = visible(driver, by);
        return e == null ? null : e.getAttribute("value");
    }

    /** frontend-library-select (id = maydon nomi): variantni aniq matn bo'yicha tanlaydi. */
    void tanla(String id, String yozuv, String aniq) {
        WebElement in = waitFor(() -> visible(driver, By.id(id)), 8);
        Assert.assertNotNull(in, "Ro'yxat yo'q: " + id);
        WebElement ctrl = (WebElement) js().executeScript("return arguments[0].closest('[class*=\"control\"]') || arguments[0];", in);
        js().executeScript("arguments[0].scrollIntoView({block:'center'})", ctrl);
        try { ctrl.click(); } catch (Exception e) { jsClick(driver, ctrl); }
        if (yozuv != null) in.sendKeys(yozuv);
        WebElement op = waitFor(() -> {
            for (WebElement o : driver.findElements(By.cssSelector("[id*='-option-'],[class*='__option'],[role=option]")))
                try { if (o.isDisplayed() && o.getText().trim().equalsIgnoreCase(aniq)) return o; } catch (Exception ignore) {}
            return null;
        }, 8);
        if (op == null) {
            Object bor = js().executeScript("return [...document.querySelectorAll('[id*=-option-],[class*=__option],[role=option]')].map(o=>o.innerText.trim()).join(' | ');");
            in.sendKeys(Keys.ESCAPE);
            Assert.fail("'" + id + "' ro'yxatida '" + aniq + "' yo'q. Bor: " + bor);
        }
        jsClick(driver, op);
        sleep(600);
    }

    /** Formani yuboradi; saqlansa (URL /create dan chiqsa) true. */
    boolean yubor(List<String> xabar) {
        jsClick(driver, lastVisible(driver, By.xpath("//main//button[@type='submit']")));
        Set<String> yig = new LinkedHashSet<>();
        imzoYoki(() -> { yig.addAll(toasts(driver)); return !driver.getCurrentUrl().contains("/create"); }, 10);
        if (xabar != null) { xabar.addAll(formaXatolari()); if (xabar.isEmpty()) xabar.addAll(yig); }
        return !driver.getCurrentUrl().contains("/create");
    }

    /** Maydonlar ostidagi qizil xato yozuvlari. */
    List<String> formaXatolari() {
        Object o = js().executeScript(
            "return [...document.querySelectorAll('main *')].filter(e=>e.children.length===0 && e.offsetParent && /(error|red|danger|destructive)/i.test(e.className||'') && e.innerText && e.innerText.trim().length<160).map(e=>e.innerText.trim());");
        List<String> r = new ArrayList<>();
        for (Object x : (List<?>) o) if (!r.contains(String.valueOf(x))) r.add(String.valueOf(x));
        return r;
    }

    String mainMatn() { return String.valueOf(js().executeScript("const m=document.querySelector('main'); return m? m.innerText : '';")); }

    /** "Sotuvchilar" ga STIR qo'shadi; qo'shilsa true. */
    boolean stirQosh(String stir) {
        WebElement in = waitFor(() -> visible(driver, By.cssSelector("main input[placeholder='STIR']")), 8);
        Assert.assertNotNull(in, "STIR maydoni yo'q");
        js().executeScript("arguments[0].scrollIntoView({block:'center'}); arguments[0].focus();", in);
        in.sendKeys(Keys.CONTROL + "a");
        in.sendKeys(Keys.BACK_SPACE);
        in.sendKeys(stir);
        sleep(2500); // korxona nomi serverdan tekshiriladi
        WebElement b = in.findElement(By.xpath("./following::button[1]"));
        if (!b.isEnabled()) { System.out.println("  STIR " + stir + ": 'Qo'shish' tugmasi yopiq"); return false; }
        String oldin = mainMatn();
        jsClick(driver, b);
        sleep(1500);
        String keyin = mainMatn();
        return !keyin.equals(oldin) && keyin.contains(stir);
    }

    /** Litepicker: inputni bosib, oy/yilni tanlab, kunni bosadi. v = dd.MM.yyyy. Maydonda qolgan qiymatni qaytaradi. */
    String sana(String id, String v) {
        WebElement e = visible(driver, By.id(id));
        js().executeScript("arguments[0].scrollIntoView({block:'center'})", e);
        realClick(driver, e);
        sleep(800);
        String[] p = v.split("\\.");
        String lp = "const lp=[...document.querySelectorAll('.litepicker')].find(x=>x.offsetParent||getComputedStyle(x).display==='block');";
        js().executeScript(lp + "if(!lp) return;" +
            "const set=(s,val)=>{ if(s && s.value!==String(val)){ s.value=String(val); s.dispatchEvent(new Event('change',{bubbles:true})); } };" +
            "set(lp.querySelector('select.month-item-year'), arguments[1]); set(lp.querySelector('select.month-item-name'), arguments[0]);",
            Integer.parseInt(p[1]) - 1, p[2]);
        sleep(500);
        Object c = js().executeScript(lp + "if(!lp) return 'kalendar yo`q';" +
            "const t=[...lp.querySelector('.month-item').querySelectorAll('.day-item')].find(x=>x.innerText.trim()===String(arguments[0]));" +
            "if(!t) return 'kun yo`q'; if(t.classList.contains('is-locked')) return 'kun yopiq'; t.click(); return 'ok';", Integer.parseInt(p[0]));
        sleep(600);
        String val = qiymat(By.id(id));
        if (!v.equals(val)) new org.openqa.selenium.interactions.Actions(driver).sendKeys(Keys.ESCAPE).perform();
        System.out.println("  " + id + " <- " + v + ": '" + val + "' (" + c + ")");
        return val;
    }

    static boolean sanaBor(String v) { return v != null && v.matches(".*\\d.*"); } // bo'sh niqob "__.__.____"

    /** Nomi shu so'z bilan boshlanadigan limitlarni o'chiradi; o'chirilganlar soni. */
    int limitlarniOchir(String nomBoshi) {
        kim("admin2");
        int n = 0;
        for (int t = 0; t < 10; t++) {
            driver.get(Config.adminUrl() + URL);
            jadvalKut(driver);
            sleep(1500);
            WebElement row = null;
            for (WebElement r : driver.findElements(By.cssSelector("main tbody tr"))) {
                List<WebElement> td = r.findElements(By.cssSelector("td"));
                if (td.size() > 2 && td.get(1).getText().trim().startsWith(nomBoshi)) { row = r; break; }
            }
            if (row == null) break;
            String nom = row.findElements(By.cssSelector("td")).get(1).getText().trim();
            List<WebElement> td = row.findElements(By.cssSelector("td"));
            List<WebElement> b = td.get(td.size() - 1).findElements(By.cssSelector("button, a, [role=button]"));
            WebElement del = null;
            for (WebElement x : b) {
                String s = (x.getText() + " " + x.getAttribute("title") + " " + x.getAttribute("aria-label")).toLowerCase();
                if (s.contains("chirish") || s.contains("удал")) del = x;
            }
            if (del == null && !b.isEmpty()) {
                jsClick(driver, b.get(b.size() - 1));
                sleep(800);
                del = waitFor(() -> lastVisible(driver, By.xpath("//*[not(self::main)][contains(normalize-space(.),'chirish')][not(*) or self::button or @role='menuitem' or self::li]")), 4);
            }
            if (del == null) { dump("kl_ochirish_tugma_yoq"); break; }
            jsClick(driver, del);
            sleep(1000);
            WebElement izoh = lastVisible(driver, By.cssSelector("[role=dialog] textarea, [class*=modal] textarea"));
            if (izoh != null) izoh.sendKeys("Avtotest: tozalash");
            WebElement ok = waitFor(() -> lastVisible(driver, By.xpath(DLG_X + "//button[contains(normalize-space(.),'chirish') or normalize-space(.)='Ha' or normalize-space(.)='Tasdiqlash']")), 5);
            if (ok != null) jsClick(driver, ok);
            Set<String> yig = new LinkedHashSet<>();
            imzoYoki(() -> { yig.addAll(toasts(driver)); return yig.stream().anyMatch(s -> s.contains("Muvaffaqiyatli")); }, 10);
            System.out.println("  o'chirildi: '" + nom + "' " + yig);
            n++;
        }
        return n;
    }

    // ====================================================================== testlar
    @Test(priority = 0, description = "Oldingi run'lardan qolgan avtotest limitlarini o'chirish")
    public void k00_tozalash() {
        System.out.println("Oldingi avtotest limitlari o'chirildi: " + limitlarniOchir(NOM_BOSHI));
    }

    @Test(priority = 1, description = "Limit formasi: salbiy holatlar (forma saqlanmasligi kerak)")
    public void k01_formaSalbiy() {
        formaOch();
        List<String> x = new ArrayList<>();
        kutilgan(!yubor(x), "F-1: bo'sh forma saqlanmaydi " + x);
        yoz(By.name("name"), NOM_BOSHI + " salbiy");
        tanla("mainProduct", MAHSULOT.substring(0, Math.min(4, MAHSULOT.length())), MAHSULOT);
        x.clear();
        kutilgan(!yubor(x), "F-2: sotuvchi qo'shilmagan — saqlanmaydi " + x);
        kutilgan(!stirQosh("000000001"), "F-3: mavjud bo'lmagan STIR qo'shilmaydi");
        Assert.assertTrue(stirQosh(SOTUVCHI), "Sotuvchi " + SOTUVCHI + " qo'shilmadi");
        kutilgan(!stirQosh(SOTUVCHI), "F-4: bir STIR ikki marta qo'shilmaydi");
        x.clear();
        kutilgan(!yubor(x), "F-5: oddiy va vagon limiti bo'sh — saqlanmaydi " + x);
        yoz(By.name("limitRegular"), LIMIT_TN);
        x.clear();
        kutilgan(!yubor(x), "F-6: o'lchov birligi tanlanmagan — saqlanmaydi " + x);
        yoz(By.name("limitRegular"), "-5");
        String v = qiymat(By.name("limitRegular"));
        kutilgan(!v.contains("-"), "F-7: manfiy son kiritilmaydi (maydonda '" + v + "')");
        yoz(By.name("limitRegular"), "1.555");
        v = qiymat(By.name("limitRegular"));
        kutilgan(!v.replace(",", ".").equals("1.555"), "F-8: 2 xonadan ortiq kasr kiritilmaydi (maydonda '" + v + "')");
        yoz(By.name("limitRegular"), LIMIT_TN);
        tanla("unitType", null, "tonna");
        DateTimeFormatter f = DateTimeFormatter.ofPattern("dd.MM.yyyy");
        sana("startDate", LocalDate.now().format(f));
        String tugash = sana("endDate", LocalDate.now().minusDays(1).format(f));
        if (!sanaBor(tugash)) kutilgan(true, "F-9: boshlanishdan oldingi tugash sanasini tanlab bo'lmaydi (kun yopiq)");
        else { x.clear(); kutilgan(!yubor(x), "F-9: tugash sanasi boshlanishdan oldin — saqlanmaydi " + x); }
        // xavfsizlik: forma tasodifan saqlanib ketgan bo'lsa — o'chiriladi (sinovga ta'sir qilmasin)
        if (!driver.getCurrentUrl().contains("/create")) {
            System.out.println("  DIQQAT: salbiy forma saqlanib ketdi, o'chirilmoqda");
            limitlarniOchir(NOM_BOSHI + " salbiy");
        }
        yakuniyTekshiruv();
    }

    @Test(priority = 2, alwaysRun = true, description = "Limit yaratish: NEXTGEN, Винфос, 10 tonna, muddatsiz")
    public void k02_limitYaratish() {
        formaOch();
        limitNomi = NOM_BOSHI + " " + MAHSULOT + " " + LIMIT_TN + " tn " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd.MM HH:mm"));
        yoz(By.name("name"), limitNomi);
        tanla("mainProduct", MAHSULOT.substring(0, Math.min(4, MAHSULOT.length())), MAHSULOT);
        Assert.assertTrue(stirQosh(SOTUVCHI), "Sotuvchi " + SOTUVCHI + " qo'shilmadi");
        yoz(By.name("limitRegular"), LIMIT_TN);
        tanla("unitType", null, "tonna");
        Assert.assertTrue(sanaBor(sana("startDate", LocalDate.now().format(DateTimeFormatter.ofPattern("dd.MM.yyyy")))), "Boshlanish sanasi tanlanmadi");
        yoz(By.name("reason"), "Avtotest: kontrakt limiti " + LIMIT_TN + " tn");
        List<String> x = new ArrayList<>();
        boolean ok = yubor(x);
        if (!ok) dump("kl_limit_saqlanmadi");
        Assert.assertTrue(ok, "Limit saqlanmadi: " + x);
        limitUrl = driver.getCurrentUrl();
        System.out.println("LIMIT: " + limitNomi + " -> " + limitUrl);
        driver.get(Config.adminUrl() + URL);
        jadvalKut(driver);
        WebElement r = waitFor(() -> uz.ebirja.pages.Jadval.qator(driver, limitNomi), 15);
        String t = r == null ? "qator yo'q" : clean(r.getText());
        kutilgan(r != null && t.contains("Sotuvchilar") && t.contains(MAHSULOT) && t.contains(LIMIT_TN + " tonna") && t.contains("Muddatsiz") && t.contains("Faol"),
                "L-1: ro'yxatda: " + t);
        for (WebElement q : driver.findElements(By.cssSelector("main tbody tr")))
            if (q.getText().contains(MAHSULOT) && !q.getText().contains(limitNomi) && q.getText().contains("Faol"))
                System.out.println("  DIQQAT: shu mahsulotga boshqa faol limit ham bor: " + clean(q.getText()));
        yakuniyTekshiruv();
    }

    @Test(priority = 3, dependsOnMethods = "k02_limitYaratish", description = "Zarnigor NEXTGEN nomidan 2 ta kontrakt (tonna, 1 tn/lot), admin1 3 rolda tasdiqlaydi")
    public void k03_kontraktlar() {
        PRODUCT = MAHSULOT;
        java.util.function.Consumer<KontraktForma> tonna = f -> {
            f.SELECT_TANLOV.put("O'lchov birligi", "tonna");
            f.fillSelects();
            f.set("amount", "1");
            Assert.assertEquals(formaQiymat("O'lchov birligi"), "tonna", "Kontraktda o'lchov birligi tonna tanlanmadi");
        };
        String tayyor = Config.getOr("kl.vaqtlar", "");
        if (!tayyor.isEmpty()) {
            int i = 1;
            for (String v : tayyor.split(",")) { Kontrakt k = new Kontrakt("K" + i++); k.vaqt = v.trim(); K.put(k.kod, k); }
            guruh = "Boshqalar";
            System.out.println("Oldin yuborilgan kontraktlar ishlatiladi: " + tayyor);
        } else {
            Map<String, java.util.function.Consumer<KontraktForma>> m = new LinkedHashMap<>();
            m.put("K1", tonna);
            m.put("K2", tonna);
            kontraktlarYarat(m);
        }
        birlik = "tonna";
        hammasiniTasdiqla(new HashMap<>());
    }

    @Test(priority = 4, dependsOnMethods = "k03_kontraktlar", description = "Izzatillo savdo vaqtini ochadi, Zarnigor 2 kontraktni savdoga chiqaradi")
    public void k04_savdo() {
        // RegAsos.savdoVaqtiniOch dagi kabi, lekin savdo davomiyligi bu test uchun (takliflar ko'p)
        for (int u = 1; ; u++) {
            try { savdoVaqtiOch(); break; }
            catch (AssertionError e) {
                System.out.println("3) savdo vaqti yaratilmadi (" + u + "-urinish): " + cut(e.getMessage(), 150));
                if (u >= 3) throw e;
                sleep(60_000);
            }
        }
        kim("trader1");
        kim("trader2");
        waitUntil(elonStart.plusSeconds(5), "e'lon vaqti");
        for (Kontrakt k : K.values()) savdogaChiqar(k, LOT);
        savdoQoyildi = true;
        kim("trader1");
        savdoSahifasi();
        waitUntil(savdoStart.plusSeconds(3), "savdo boshlanishi");
    }

    void savdoVaqtiOch() {
        kim("admin2");
        boolean kechki = java.time.LocalTime.now().isAfter(java.time.LocalTime.of(14, 0));
        String session = kechki ? "Kechki sessiya" : "Ertalabki sessiya";
        driver.get(Config.adminUrl() + "/uz/moderationv2/sales-schedule/auction-sales-2/trade-session");
        jadvalKut(driver);
        int n = 0;
        for (int t = 0; t < 20 && n < driver.findElements(By.cssSelector("main tbody tr")).size(); t++) if (!qatorniOchir(n)) n++;
        LocalDateTime b = LocalDateTime.now().withSecond(0).withNano(0).plusMinutes(1);
        elonStart = b;
        savdoStart = b.plusMinutes(ELON_MIN);
        savdoEnd = savdoStart.plusMinutes(SAVDO_DAQ);
        savdoYarat(session, kechki ? "Sotish uchun e'lon berish (Kechki sessiya)" : "Sotish uchun e'lon berish (ertalabki sessiya)", null, elonStart, savdoStart);
        savdoYarat(session, session, guruh == null || guruh.isBlank() ? "Boshqalar" : guruh, savdoStart, savdoEnd);
        System.out.println("3) Savdo: e'lon " + elonStart.format(HM) + "-" + savdoStart.format(HM) + ", savdo (" + guruh + ") " + savdoStart.format(HM) + "-" + savdoEnd.format(HM));
    }

    /**
     * Taklif beradi va kutilgan natijani yozib boradi. Holat "Mening takliflarim"da o'qilsa — darhol tekshiriladi;
     * o'qilmasa (ustun ekrandan tashqarida) — yakuniy tekshiruv (limit kartasi va sotuvchi tarixi) hal qiladi.
     */
    void taklif(String mijoz, String kod, String lot, boolean qabul, String nima) {
        String to = nima + " [" + mijoz + ", " + kod + " №" + K.get(kod).raqam + ", " + lot + " tn]";
        if (LocalDateTime.now().isAfter(savdoEnd.minusSeconds(5))) { kutilgan(false, to + ": savdo vaqti tugadi"); return; }
        int[] s = kutilganSon.computeIfAbsent(mijoz, x -> new int[2]);
        if (qabul) s[0]++; else { s[1]++; kutilganLimitRad++; }
        try {
            String h = taklifBer(K.get(kod), mijoz, lot, null, to);
            if (h.toLowerCase().contains("yetarli emas")) { pulsiz.add(mijoz); kutilgan(false, to + ": mijoz hisobida pul yetarli emas"); return; }
            boolean oqildi = !h.startsWith("QABUL QILINMADI");
            if (oqildi) kutilgan(kodMi(h, qabul ? 2 : 4), to + " — kutilgan " + (qabul ? "qabul (2)" : "rad (4)") + ", natija: " + h);
            else System.out.println("  (" + to + ": holat panelda ko'rinmadi — yakuniy tekshiruvda)");
        } catch (Throwable e) {
            dump("kl_taklif_xato");
            kutilgan(false, to + ": " + cut(String.valueOf(e.getMessage()), 200));
        }
    }

    @Test(priority = 5, dependsOnMethods = "k04_savdo", description = "Ijobiy: limit ichidagi takliflar qabul qilinadi")
    public void k05_ijobiy() {
        shart(savdoQoyildi && savdoEnd != null, "savdo ochilmagan");
        kim("trader1");
        savdoSahifasi();
        taklif(A, "K1", "3", true, "P-1: A 3 tn (jami 3)");
        taklif(A, "K2", "4", true, "P-2: A boshqa kontraktdan 4 tn (jami 7)");
        taklif(A, "K1", "3", true, "P-3: A yana 3 tn (jami 10 = limit)");
        taklif(C, "K2", "5", true, "P-4: C 5 tn (boshqa xaridorning limiti alohida)");
        yakuniyTekshiruv();
    }

    @Test(priority = 6, dependsOnMethods = "k04_savdo", alwaysRun = true, description = "Salbiy: limitdan oshgan takliflar to'liq rad etiladi")
    public void k06_salbiy() {
        shart(savdoQoyildi && savdoEnd != null, "savdo ochilmagan");
        kim("trader1");
        savdoSahifasi();
        taklif(A, "K1", "1", false, "N-1: A limit to'lgan, yana 1 tn");
        taklif(A, "K2", "1", false, "N-2: A limit to'lgan, boshqa kontraktdan 1 tn (ikkala kontrakt bitta limitda)");
        taklif(B, "K1", "11", false, "N-3: B bitta taklifda 11 tn — to'liq rad (10 tn qismi ham qabul qilinmaydi)");
        taklif(B, "K1", "10", true, "N-4: B rad etilgan taklif hisobga kirmaydi — 10 tn qabul");
        taklif(B, "K2", "1", false, "N-5: B limit to'lgan, boshqa kontraktdan 1 tn");
        taklif(C, "K1", "6", false, "N-6: C 5 + 6 = 11 tn — rad");
        taklif(C, "K1", "5", true, "N-7: C 5 + 5 = 10 tn — qabul");
        taklifRad(K.get("K1"), A, "0", null, "N-8: 0 lot");
        yakuniyTekshiruv();
    }

    @Test(priority = 7, dependsOnMethods = "k02_limitYaratish", alwaysRun = true, description = "'Ishlatilgan miqdor': har bir xaridor 10 / 10 tonna, qabul/rad soni")
    public void k07_ishlatilganMiqdor() {
        shart(limitUrl != null && !kutilganSon.isEmpty(), "limit yoki takliflar yo'q");
        kim("admin2");
        for (int u = 0; u < 3; u++) {
            driver.get(limitUrl);
            sleep(3000);
            jadvalKut(driver);
            if (kutilganSon.keySet().stream().allMatch(s -> uz.ebirja.pages.Jadval.qator(driver, s) != null)) break;
        }
        dump("kl_ishlatilgan_miqdor");
        for (Map.Entry<String, int[]> e : kutilganSon.entrySet()) {
            WebElement r = uz.ebirja.pages.Jadval.qator(driver, e.getKey());
            String t = r == null ? "qator yo'q" : clean(r.getText());
            String kutil = e.getValue()[0] + " / " + e.getValue()[1];
            kutilgan(t.contains(LIMIT_TN + " / " + LIMIT_TN + " tonna") && t.endsWith(kutil),
                    "U: " + e.getKey() + " — kutilgan '" + LIMIT_TN + " / " + LIMIT_TN + " tonna', qabul/rad = " + kutil + "; jadvalda: " + t);
        }
        yakuniyTekshiruv();
    }

    /** Zarnigorning "Arizalar tarixi": shu kontraktlar bo'yicha qatorlar (holat matni bilan). */
    @SuppressWarnings("unchecked")
    List<String> sotuvchiTarixi() {
        kim("trader2"); // Zarnigor
        driver.get(Config.traderUrl() + "/uz/trader/sales/auction-sales?tradeTab=SELL");
        sleep(1500);
        jsClick(driver, waitFor(() -> visible(driver, By.xpath("//*[normalize-space(text())='Arizalar tarixi']")), 20));
        sleep(3000);
        sahifada100(driver);
        List<String> raqam = new ArrayList<>();
        for (Kontrakt k : K.values()) raqam.add(k.raqam);
        List<Object> rows = (List<Object>) js().executeScript(
            "return [...document.querySelectorAll('main tbody tr')].map(r=>[...r.querySelectorAll('td')].map(c=>c.innerText.trim().replace(/\\s+/g,' ')));");
        List<String> r = new ArrayList<>();
        for (Object o : rows) {
            List<String> td = (List<String>) o;
            if (td.stream().anyMatch(raqam::contains) && td.stream().anyMatch(MAHSULOT::equals)) r.add(String.join(" | ", td));
        }
        return r;
    }

    @Test(priority = 8, dependsOnMethods = "k06_salbiy", alwaysRun = true, description = "Sotuvchi tarixi: rad etilganlar 'Limitdan oshib ketdi' bilan")
    public void k08_sotuvchiTarixi() {
        List<String> t = sotuvchiTarixi();
        t.forEach(x -> System.out.println("  tarix: " + x));
        long limit = t.stream().filter(x -> x.contains("Limitdan oshib ketdi")).count();
        long pul = t.stream().filter(x -> x.toLowerCase().contains("yetarli emas")).count();
        kutilgan(limit == kutilganLimitRad, "T-1: 'Limitdan oshib ketdi' bilan rad etilganlar: " + limit + " (kutilgan " + kutilganLimitRad + ")");
        kutilgan(pul == 0, "T-2: 'Pul mablag'i yetarli emas' bilan rad etilganlar yo'q (" + pul + ")");
        yakuniyTekshiruv();
    }

    @Test(priority = 9, dependsOnMethods = "k02_limitYaratish", alwaysRun = true, description = "Limitni o'chirish; keyin shu sessiyada cheklov ishlamaydi")
    public void k09_limitniOchirish() {
        if (Boolean.parseBoolean(Config.getOr("kl.qoldir", "false"))) { System.out.println("kl.qoldir=true: limit qoldirildi: " + limitUrl); return; }
        int n = limitlarniOchir(limitNomi);
        kutilgan(n == 1, "D-1: limit o'chirildi");
        driver.get(Config.adminUrl() + URL);
        jadvalKut(driver);
        sleep(1500);
        kutilgan(uz.ebirja.pages.Jadval.qator(driver, limitNomi) == null, "D-2: o'chirilgan limit ro'yxatda yo'q");
        // limit o'chgach: limiti to'lgan A yana 1 tn ola oladi (sotuvchi tarixida yangi rad yozuvi chiqmaydi)
        if (savdoEnd != null && savdoQoyildi && LocalDateTime.now().isBefore(savdoEnd.minusSeconds(40))) {
            long oldin = sotuvchiTarixi().stream().filter(x -> x.contains("Limitdan oshib ketdi")).count();
            kim("trader1");
            savdoSahifasi();
            String h = taklifBer(K.get("K2"), A, "1", null, "D-3: limit o'chirilgandan keyin A 1 tn");
            if (!h.startsWith("QABUL QILINMADI")) kutilgan(kodMi(h, 2), "D-3: limit o'chirilgandan keyin A 1 tn qabul qilinadi — " + h);
            sleep(3000);
            long keyin = sotuvchiTarixi().stream().filter(x -> x.contains("Limitdan oshib ketdi")).count();
            kutilgan(keyin == oldin, "D-3: limit o'chirilgandan keyin yangi 'Limitdan oshib ketdi' yozuvi yo'q (" + oldin + " -> " + keyin + ")");
        } else System.out.println("  D-3 o'tkazildi: savdo vaqti tugagan");
        yakuniyTekshiruv();
    }
}
