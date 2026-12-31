package com.personal.jdassistant;

import android.app.Activity;
import android.content.Intent;
import android.content.ComponentName;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowInsets;
import android.provider.Settings;
import android.content.SharedPreferences;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    private WebView webView;
    private static final String JD_PACKAGE = "com.jingdong.app.mall";
    private static final String PREFS = "jd_claim_assistant";

    public class AndroidBridge {
        @JavascriptInterface
        public boolean openJdApp() {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage(JD_PACKAGE);
                if (launch == null) return false;
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launch);
                return true;
            } catch (Exception e) { return false; }
        }

        @JavascriptInterface
        public boolean openJdBeanCenter() {
            // JD's app-level route to the "领京豆" center. This is a best-effort
            // deep link; JD may change or remove internal routes at any time.
            final String route = "openApp.jdMobile://virtual?params=%7B%22category%22%3A%22jump%22%2C%22modulename%22%3A%22JDReactCollectJDBeans%22%2C%22des%22%3A%22jdreactcommon%22%2C%22param%22%3A%7B%22page%22%3A%22collectJDBeansHomePage%22%7D%7D";
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(route));
                intent.setPackage(JD_PACKAGE);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return true;
            } catch (Exception e) {
                return openJdApp();
            }
        }

        @JavascriptInterface
        public boolean openJdUrl(String value) {
            try {
                Uri uri = Uri.parse(value);
                String scheme = uri.getScheme();
                if (scheme == null || !(scheme.equals("https") || scheme.equals("http"))) return false;
                Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                intent.setPackage(JD_PACKAGE);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { startActivity(intent); return true; }
                catch (Exception appError) {
                    intent.setPackage(null);
                    startActivity(intent);
                    return true;
                }
            } catch (Exception e) { return false; }
        }

        @JavascriptInterface
        public void openAccessibilitySettings() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        }

        @JavascriptInterface
        public boolean startOneClaimAttempt(String taskName, String accountId) {
            if (!isAccessibilityServiceEnabled()) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean("auto_claim_enabled", false)
                    .putString("claim_state", "idle")
                    .putString("last_result", "请先开启本助手的无障碍服务")
                    .apply();
                return false;
            }
            String selected = taskName == null ? "其他活动" : taskName.trim();
            if (selected.isEmpty()) selected = "其他活动";
            long now = System.currentTimeMillis();
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("selected_task", selected)
                .putString("attempt_account_id", accountId == null ? "" : accountId)
                .putLong("attempt_id", now)
                .putLong("attempt_started_at", now)
                .putBoolean("auto_claim_enabled", true)
                .putString("claim_state", "waiting_page")
                .putString("last_result", selected + "：已启动识别，等待对应福利页面")
                .apply();
            return true;
        }

        private boolean isAccessibilityServiceEnabled() {
            String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            String component = new ComponentName(
                MainActivity.this, JdClaimAccessibilityService.class).flattenToString();
            return enabled != null && enabled.contains(component);
        }

        @JavascriptInterface
        public void stopClaimAttempt() {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean("auto_claim_enabled", false)
                .putString("claim_state", "stopped")
                .putString("last_result", "已由用户停止")
                .apply();
        }

        @JavascriptInterface
        public void markUserVerified(String unit, String incomeName, String accountId) {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String task = p.getString("selected_task", "");
            String attemptAccountId = p.getString("attempt_account_id", "");
            String source = incomeName == null ? "" : incomeName.trim();
            boolean matchingIncome =
                ("京豆签到".equals(task) && "beans".equals(unit)
                    && source.contains("京豆") && source.contains("签到"))
                || ("宠汪汪".equals(task) && "beans".equals(unit)
                    && source.contains("宠汪汪"))
                || (("每日红包".equals(task) || "京东红包".equals(task))
                    && ("redpacket".equals(unit) || "yuan".equals(unit))
                    && source.contains("红包"))
                || ("游戏福利".equals(task)
                    && ("beans".equals(unit) || "redpacket".equals(unit) || "yuan".equals(unit))
                    && source.contains("游戏"));
            if (matchingIncome && accountId != null && accountId.equals(attemptAccountId)
                    && "clicked_unverified".equals(p.getString("claim_state", ""))) {
                p.edit()
                    .putString("claim_state", "user_verified")
                    .putString("last_result", task + "：用户已手动登记对应类型的实际到账")
                    .apply();
            }
        }

        @JavascriptInterface
        public String getClaimStatus() {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            boolean waiting = p.getBoolean("auto_claim_enabled", false);
            long now = System.currentTimeMillis();
            long startedAt = p.getLong("attempt_started_at", 0L);
            String state = p.getString("claim_state", "idle");
            long lastActionAt = p.getLong("last_action_time", 0L);
            if ("verifying".equals(state) && lastActionAt > 0L && now - lastActionAt > 20000L) {
                p.edit()
                    .putBoolean("auto_claim_enabled", false)
                    .putString("claim_state", "clicked_unconfirmed")
                    .putString("last_result", "已点击签到按钮，但20秒内未识别到成功提示；不能确认领取成功")
                    .putLong("verification_time", now)
                    .apply();
                waiting = false;
                state = "clicked_unconfirmed";
            }
            if (waiting && startedAt > 0L && now - startedAt > 180000L) {
                p.edit()
                    .putBoolean("auto_claim_enabled", false)
                    .putString("claim_state", "timeout")
                    .putString("last_result", "识别等待超过3分钟，已自动停止；请重新打开京豆签到页面后再试")
                    .apply();
                waiting = false;
                state = "timeout";
            }
            String suffix = "verifying".equals(state)
                ? "（正在核对京东页面反馈，最多20秒）"
                : (waiting ? "（正在等待京豆签到按钮，最长3分钟）" : "");
            return p.getString("last_result", "尚未执行") + suffix;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);
        // Android 15+ enforces edge-to-edge for apps targeting SDK 35.
        // Keep the local WebView UI clear of status/navigation bars on phones
        // and tablets while retaining the system's normal inset dispatch.
        webView.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(
                insets.getSystemWindowInsetLeft(),
                insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(),
                insets.getSystemWindowInsetBottom()
            );
            return insets;
        });
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDefaultTextEncodingName("UTF-8");
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.setWebViewClient(new WebViewClient());
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}