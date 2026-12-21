package page.claras.pandemonium;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import static org.junit.Assert.*;

public class PersonalLifeNavigationTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();

    @Test public void nativeNavigationRetainsItsWebViewAndUsesTheCurrentTheme() throws Exception {
        new SecureSessionStore(context).clear();
        CountDownLatch cleared = new CountDownLatch(1);
        instrumentation.runOnMainSync(() -> CookieManager.getInstance().removeAllCookies(ignored -> cleared.countDown()));
        assertTrue(cleared.await(10, TimeUnit.SECONDS));
        Activity main = instrumentation.startActivitySync(new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(PersonalLifeActivity.class.getName(), null, false);
        Activity nativePage = null;
        try {
            AtomicReference<WebView> web = new AtomicReference<>();
            instrumentation.runOnMainSync(() -> web.set(findWeb(main.getWindow().getDecorView())));
            assertNotNull(web.get());
            String finance = "https://claras.page/finance/";
            instrumentation.runOnMainSync(() -> {
                web.get().stopLoading();
                web.get().loadDataWithBaseURL(finance,
                    "<html data-theme='light'><body><nav class='pandemonium-managed-nav'>"
                        + "<a href='/finance/'>Finance</a><a href='/personal-life/'>Personal Life</a>"
                        + "</nav></body></html>", "text/html", "utf-8", finance);
            });
            assertFinanceFixture(main, web.get(), finance);
            instrumentation.runOnMainSync(() -> web.get().evaluateJavascript(
                "document.querySelector('a[href=\"/personal-life/\"]').click()", null));
            nativePage = instrumentation.waitForMonitorWithTimeout(monitor, 8_000);
            assertNotNull(nativePage);
            assertTrue(nativePage.getIntent().getBooleanExtra(PersonalLifeActivity.LIGHT_THEME, false));
            Activity nativeView = nativePage;
            instrumentation.runOnMainSync(() -> {
                Button work = findButton(nativeView.getWindow().getDecorView(), "Work");
                assertNotNull(work);
                assertNotNull(findButton(nativeView.getWindow().getDecorView(), "Finance"));
                assertNotNull(findButton(nativeView.getWindow().getDecorView(), "Transport"));
                Button personalLife = findButton(nativeView.getWindow().getDecorView(), "Personal Life");
                assertNotNull(personalLife);
                assertTrue(personalLife.isSelected());
                web.get().setWebViewClient(new WebViewClient(){
                    @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                        return new WebResourceResponse("text/html", "utf-8", new ByteArrayInputStream(
                            "<html><body>Navigation fixture</body></html>".getBytes(StandardCharsets.UTF_8)));
                    }
                });
                assertTrue(work.performClick());
            });
            WorkNavigationTest.assertUrl(instrumentation, main, "https://claras.page/work/");
            instrumentation.runOnMainSync(main::onBackPressed);
            assertFinanceFixture(main, web.get(), finance);
            instrumentation.runOnMainSync(() -> assertSame(web.get(), findWeb(main.getWindow().getDecorView())));
        } finally {
            instrumentation.removeMonitor(monitor);
            Activity close = nativePage;
            instrumentation.runOnMainSync(() -> {
                if (close != null && !close.isFinishing()) close.finish();
                main.finish();
            });
        }
    }

    private void assertFinanceFixture(Activity activity, WebView web, String url) throws Exception {
        WorkNavigationTest.assertRequestedUrl(instrumentation, activity, url);
        long deadline = android.os.SystemClock.elapsedRealtime() + 8_000;
        do {
            CountDownLatch observed = new CountDownLatch(1);
            AtomicReference<String> result = new AtomicReference<>();
            instrumentation.runOnMainSync(() -> web.evaluateJavascript(
                "document.querySelector('a[href=\"/finance/\"]')?.textContent", value -> {
                    result.set(value);
                    observed.countDown();
                }));
            assertTrue(observed.await(5, TimeUnit.SECONDS));
            if ("\"Finance\"".equals(result.get())) return;
            Thread.sleep(100);
        } while (android.os.SystemClock.elapsedRealtime() < deadline);
        fail("Finance fixture document did not load");
    }

    private static WebView findWeb(View view) {
        if (view instanceof WebView) return (WebView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                WebView match = findWeb(group.getChildAt(i));
                if (match != null) return match;
            }
        }
        return null;
    }

    private static Button findButton(View view, String text) {
        if (view instanceof Button && text.contentEquals(((Button) view).getText())) return (Button) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                Button match = findButton(group.getChildAt(i), text);
                if (match != null) return match;
            }
        }
        return null;
    }
}
