package uz.ebirja.base;

import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;

import java.util.regex.Pattern;

/**
 * Oddiy ChromeDriver, faqat sahifa ochilganda (driver.get) server xatosi tekshiriladi:
 * sayt yangilanayotgan (deploy) paytda 502 / 503 / 504 sahifasi chiqsa, 10 soniya kutib sahifa qayta ochiladi
 * (ko'pi bilan 3 marta). Har bir urinish logga yoziladi, shuning uchun xato yashirinib qolmaydi.
 */
public class BirjaDriver extends ChromeDriver {
    static final int KUTISH_S = 10, URINISH = 3;
    private static final Pattern SERVER_XATO = Pattern.compile(
            "\\b(502|503|504)\\b[^\\n]{0,40}(bad gateway|service (temporarily )?unavailable|gateway time-?out)", Pattern.CASE_INSENSITIVE);

    public BirjaDriver(ChromeOptions o) { super(o); }

    @Override
    public void get(String url) {
        super.get(url);
        for (int u = 1; u <= URINISH; u++) {
            String xato = serverXatosi();
            if (xato == null) return;
            System.out.println("SERVER XATOSI (" + xato + "): " + url + " -> " + KUTISH_S + " s kutib qayta ochiladi (" + u + "/" + URINISH + ")");
            try { Thread.sleep(KUTISH_S * 1000L); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            super.get(url);
        }
        String xato = serverXatosi();
        if (xato != null) System.out.println("SERVER XATOSI (" + xato + "): " + url + " " + URINISH + " marta qayta ochilganda ham tuzalmadi");
    }

    /** Sahifa server xatosi sahifasi bo'lsa, uning qisqa matni (masalan "502 Bad Gateway"), aks holda null. */
    String serverXatosi() {
        try {
            Object t = executeScript("return document.title + '\\n' + (document.body ? document.body.innerText.slice(0, 300) : '')");
            java.util.regex.Matcher m = SERVER_XATO.matcher(String.valueOf(t));
            return m.find() ? m.group().replaceAll("\\s+", " ") : null;
        } catch (Exception e) { return null; }
    }
}
