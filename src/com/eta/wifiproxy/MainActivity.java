package com.eta.wifiproxy;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.net.Uri;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** 两种 Root 代理范围共用同一个表单；切换选择不会修改网络。 */
public class MainActivity extends Activity {
    private static final String GITHUB_REPO = "https://github.com/175cc/WiFiProxyToggle";
    private static final String CURRENT_VERSION = "2.1.3";
    private static final int COLOR_TEAL = Color.rgb(0, 150, 136);
    private static final int COLOR_BLUE = Color.rgb(3, 169, 244);
    private static final int[] PRESET_IDS = {200, 201, 202};
    private static final String[] PRESET_PORTS = {"8080", "8888", "8866"};

    private EditText hostInput;
    private EditText customPortInput;
    private RadioGroup presetPorts;
    private TextView status;
    private Button enableButton;
    private Button disableButton;
    private SharedPreferences saved;
    private ProxyRepository repository;
    private static final int WIFI = 0, GLOBAL = 1;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean WRITING = new AtomicBoolean();
    private int scope, readEpoch;
    private boolean readReady;
    private Spinner scopePicker;
    private TextView notice;
    private Button refreshButton;
    private WifiScopeRepository wifiRepository;
    private WifiScopeRepository.State shownWifi;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingInputSave;
    private boolean restoring = true;
    private boolean busy;
    private volatile boolean destroyed;

    @Override public void onCreate(Bundle savedInstanceState) {
        int noActionBarTheme = getResources().getIdentifier(
                "Theme.Material.Light.NoActionBar", "style", "android");
        if (noActionBarTheme != 0) setTheme(noActionBarTheme);
        super.onCreate(savedInstanceState);
        saved = getSharedPreferences("proxy_settings", MODE_PRIVATE);
        repository = new ProxyRepository(saved);
        wifiRepository = new WifiScopeRepository(getApplicationContext());
        int last = saved.getInt("selected_proxy_scope", saved.getBoolean("snapshot_active", false) ? GLOBAL : WIFI);
        scope = last == GLOBAL ? GLOBAL : WIFI;
        buildUi();
        ProxyNotification.requestPermissionIfNeeded(this);
        attachAutosave();
        restoring = false;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(242, 246, 248));

        TextView header = label("WiFi代理设置", 22, Color.WHITE);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), 0, dp(12), 0);
        header.setBackground(rounded(COLOR_TEAL, 0));
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(56)));

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(18), dp(18), dp(24));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        body.addView(label("作用范围", 17, 0xff666666));
        scopePicker = new Spinner(this);
        String[] options = {"仅当前 Wi-Fi", "系统全局"};
        ArrayAdapter<String> choices = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        scopePicker.setAdapter(choices);
        scopePicker.setSelection(scope);
        LinearLayout.LayoutParams scopeParams = new LinearLayout.LayoutParams(-1, dp(48));
        scopeParams.bottomMargin = dp(8);
        body.addView(scopePicker, scopeParams);

        body.addView(label("代理地址", 17, 0xff666666));
        hostInput = new EditText(this);
        hostInput.setSingleLine(true);
        hostInput.setTextSize(18);
        hostInput.setHint("例如 192.0.2.10 或 proxy.example.com");
        hostInput.setTextColor(0xff172b2a);
        hostInput.setHintTextColor(0xff8a9a99);
        hostInput.setPadding(dp(14), 0, dp(14), 0);
        hostInput.setBackground(fieldBackground());
        hostInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        hostInput.setText(saved.getString("host", ""));
        body.addView(hostInput, new LinearLayout.LayoutParams(-1, dp(54)));

        TextView portTitle = label("代理端口", 17, 0xff666666);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.topMargin = dp(14);
        body.addView(portTitle, titleParams);

        customPortInput = new EditText(this);
        customPortInput.setSingleLine(true);
        customPortInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        customPortInput.setTextSize(17);
        customPortInput.setHint("自定义端口（1–65535）");
        customPortInput.setHintTextColor(0xff888888);
        customPortInput.setText(saved.getString("custom_port", ""));
        customPortInput.setTextColor(0xff222222);
        customPortInput.setPadding(dp(14), 0, dp(14), 0);
        customPortInput.setBackground(fieldBackground());
        LinearLayout.LayoutParams customParams = new LinearLayout.LayoutParams(-1, dp(54));
        customParams.topMargin = dp(8);
        body.addView(customPortInput, customParams);

        presetPorts = new RadioGroup(this);
        presetPorts.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < PRESET_PORTS.length; i++) {
            RadioButton radio = new RadioButton(this);
            radio.setId(PRESET_IDS[i]);
            radio.setText(PRESET_PORTS[i]);
            radio.setTextSize(16);
            presetPorts.addView(radio, new RadioGroup.LayoutParams(0, dp(50), 1));
        }
        int savedId = saved.getInt("preset_port_id", PRESET_IDS[0]);
        presetPorts.check(isPresetId(savedId) ? savedId : PRESET_IDS[0]);
        presetPorts.setPadding(dp(8), dp(2), dp(8), dp(2));
        presetPorts.setBackground(rounded(Color.WHITE, 12));
        LinearLayout.LayoutParams groupParams = new LinearLayout.LayoutParams(-1, -2);
        groupParams.topMargin = dp(8);
        body.addView(presetPorts, groupParams);

        TextView portHint = label("填写自定义端口时优先使用；留空则使用上方预设", 12, 0xff778582);
        LinearLayout.LayoutParams portHintParams = new LinearLayout.LayoutParams(-1, -2);
        portHintParams.topMargin = dp(4);
        body.addView(portHint, portHintParams);

        TextView caption = label("Android 13+ · 需要 Root 权限", 16, 0xff555f5e);
        LinearLayout.LayoutParams captionParams = new LinearLayout.LayoutParams(-1, -2);
        captionParams.topMargin = dp(24);
        captionParams.bottomMargin = dp(8);
        body.addView(caption, captionParams);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        enableButton = actionButton("开启代理", COLOR_BLUE, Color.WHITE);
        disableButton = actionButton("关闭并恢复", 0xffdddddd, Color.BLACK);
        buttons.addView(enableButton, new LinearLayout.LayoutParams(0, dp(52), 1));
        View gap = new View(this);
        buttons.addView(gap, new LinearLayout.LayoutParams(dp(12), 1));
        buttons.addView(disableButton, new LinearLayout.LayoutParams(0, dp(52), 1));
        body.addView(buttons);
        enableButton.setOnClickListener(v -> applyProxy(true));
        disableButton.setOnClickListener(v -> applyProxy(false));

        status = label("● 正在读取系统代理状态…", 14, 0xff216b61);
        status.setPadding(dp(14), dp(12), dp(14), dp(12));
        status.setBackground(rounded(0xffe3f3ef, 12));
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(16);
        body.addView(status, statusParams);

        refreshButton = actionButton("刷新状态", 0xffedf1f0, 0xff216b61);
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(-1, dp(44));
        refreshParams.topMargin = dp(6);
        body.addView(refreshButton, refreshParams);
        refreshButton.setOnClickListener(v -> { if (!busy) refreshSystemState(); });
        TextView projectLink = label("项目地址：github.com/175cc/WiFiProxyToggle", 13, 0xff087f8c);
        projectLink.setClickable(true);
        projectLink.setOnClickListener(v -> openProject(GITHUB_REPO));
        LinearLayout.LayoutParams projectParams = new LinearLayout.LayoutParams(-1, -2);
        projectParams.topMargin = dp(16);
        body.addView(projectLink, projectParams);

        Button updateButton = actionButton("检查更新", 0xffedf1f0, 0xff216b61);
        LinearLayout.LayoutParams updateParams = new LinearLayout.LayoutParams(-1, dp(44));
        updateParams.topMargin = dp(8);
        body.addView(updateButton, updateParams);
        updateButton.setOnClickListener(v -> checkForUpdate(updateButton));

        notice = label("", 13, 0xff5c6262);
        notice.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams noticeParams = new LinearLayout.LayoutParams(-1, -2);
        noticeParams.topMargin = dp(14);
        body.addView(notice, noticeParams);
        setContentView(root);
        updateScopeNote();
        updateControls();
        scopePicker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                int next = position == GLOBAL ? GLOBAL : WIFI;
                if (next == scope) return;
                if (busy || WRITING.get()) { scopePicker.setSelection(scope); return; }
                scope = next;
                saved.edit().putInt("selected_proxy_scope", scope).apply();
                updateScopeNote();
                refreshSystemState();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    private void attachAutosave() {
        TextWatcher hostWatcher = new SimpleTextWatcher() {
            @Override public void changed(CharSequence text) {
                if (!restoring) scheduleInputSave();
            }
        };
        TextWatcher portWatcher = new SimpleTextWatcher() {
            @Override public void changed(CharSequence text) {
                if (!restoring) scheduleInputSave();
            }
        };
        hostInput.addTextChangedListener(hostWatcher);
        customPortInput.addTextChangedListener(portWatcher);
        presetPorts.setOnCheckedChangeListener((group, checkedId) -> {
            if (!restoring && isPresetId(checkedId)) scheduleInputSave();
        });
    }

    private void scheduleInputSave() {
        if (pendingInputSave != null) mainHandler.removeCallbacks(pendingInputSave);
        pendingInputSave = () -> {
            pendingInputSave = null;
            persistInputs(false);
        };
        mainHandler.postDelayed(pendingInputSave, 350);
    }

    private void flushPendingInputSave() {
        if (pendingInputSave == null) return;
        mainHandler.removeCallbacks(pendingInputSave);
        pendingInputSave = null;
        persistInputs(true);
    }

    private void persistInputs(boolean synchronous) {
        if (hostInput == null || customPortInput == null || presetPorts == null) return;
        SharedPreferences.Editor editor = saved.edit()
                .putString("host", hostInput.getText().toString())
                .putString("custom_port", customPortInput.getText().toString());
        int selectedId = presetPorts.getCheckedRadioButtonId();
        if (isPresetId(selectedId)) editor.putInt("preset_port_id", selectedId);
        if (synchronous) editor.commit(); else editor.apply();
    }

    private void updateScopeNote() {
        notice.setText(scope == WIFI
                ? "只修改当前已连接的 Wi-Fi，不影响移动数据或其他 Wi-Fi。关闭时恢复该网络原来的代理。若同时开了全局代理，全局通常优先。"
                : "作用于整台设备。关闭时恢复原来的全局代理；不会清除单独保存的 Wi-Fi 代理。切换范围本身不改设置。");
    }

    @Override protected void onResume() {
        super.onResume();
        if (!busy && scopePicker != null) refreshSystemState();
    }

    private void refreshSystemState() {
        if (busy || destroyed) return;
        final int mode = scope, epoch = ++readEpoch;
        readReady = false; shownWifi = null;
        updateControls();
        setStatus(mode == WIFI ? "正在读取当前 Wi-Fi 的代理…" : "正在读取系统全局代理…", 0xff555f5e, 0xffedf1f0);
        worker.execute(() -> {
            try {
                final WifiScopeRepository.State wifi = mode == WIFI ? wifiRepository.read() : null;
                final ProxyState global = mode == GLOBAL ? repository.read() : null;
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || busy || epoch != readEpoch || mode != scope) return;
                    readReady = true; shownWifi = wifi;
                    if (mode == WIFI) setStatus(wifi.describe(), 0xff216b61, 0xffe3f3ef); else showSystemState(global);
                    updateControls();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (destroyed || isFinishing() || busy || epoch != readEpoch || mode != scope) return;
                    setStatus("读取失败：" + messageOf(e), 0xff8a4b08, 0xfffff1d6);
                    updateControls();
                });
            }
        });
    }

    private void showSystemState(ProxyState state) {
        if (!ProxyState.isBlank(state.pacUrl)) {
            setStatus("● 当前使用 PAC 代理：" + state.pacUrl, 0xff216b61, 0xffe3f3ef);
        } else if (!ProxyState.isBlank(state.host) && !ProxyState.isBlank(state.port)
                && !"0".equals(state.port)) {
            String displayHost = state.host.indexOf(':') >= 0 ? "[" + state.host + "]" : state.host;
            setStatus("● 当前全局代理：" + displayHost + ":" + state.port, 0xff216b61, 0xffe3f3ef);
        } else if (state.isDisabled()) {
            setStatus("● 系统全局：无代理", 0xff216b61, 0xffe3f3ef);
        } else {
            setStatus("● 系统存在其他代理状态", 0xff8a4b08, 0xfffff1d6);
        }
    }

    private void applyProxy(boolean enabled) {
        if (busy || !readReady || WRITING.get()) return;
        final int mode = scope;
        final String network = shownWifi == null ? null : shownWifi.key;
        if (mode == WIFI && network == null) { refreshSystemState(); return; }
        final ProxyConfig config;
        if (enabled) {
            String custom = customPortInput.getText().toString().trim();
            if (custom.length() == 0) {
                int selectedId = presetPorts.getCheckedRadioButtonId();
                int index = presetIndex(selectedId);
                if (index < 0) {
                    setStatus("请选择一个预设端口或输入自定义端口", 0xff9b2525, 0xffffe7e7);
                    return;
                }
                custom = PRESET_PORTS[index];
            }
            try {
                config = ProxyConfig.parse(hostInput.getText().toString(), custom);
            } catch (IllegalArgumentException e) {
                setStatus("输入无效：" + e.getMessage(), 0xff9b2525, 0xffffe7e7);
                return;
            }
        } else {
            config = null;
        }
        ((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(hostInput.getWindowToken(), 0);
        if (!WRITING.compareAndSet(false, true)) return;
        busy = true; ++readEpoch; updateControls();
        String who = mode == WIFI ? "当前 Wi-Fi" : "系统全局";
        setStatus((enabled ? "正在设置" : "正在关闭或恢复") + who + "代理并读回…", 0xff555f5e, 0xffedf1f0);
        worker.execute(() -> {
            WifiScopeRepository.State wifi = null;
            ProxyState global = null;
            Exception problem = null;
            try {
                if (mode == WIFI) wifi = wifiRepository.change(network, config);
                else global = enabled ? repository.enable(config) : repository.disable();
            } catch (Exception e) { problem = e; }
            finally { WRITING.set(false); }
            final WifiScopeRepository.State wifiResult = wifi;
            final ProxyState globalResult = global;
            final Exception failure = problem;
            runOnUiThread(() -> {
                if (destroyed || isFinishing()) return;
                busy = false;
                if (failure != null) {
                    readReady = false; shownWifi = null;
                    setStatus("操作未确认：" + messageOf(failure) + "。可点「刷新状态」核对。", 0xff9b2525, 0xffffe7e7);
                } else {
                    readReady = true; shownWifi = wifiResult;
                    if (mode == WIFI) setStatus("已核对　" + wifiResult.describe(), 0xff216b61, 0xffe3f3ef);
                    else showSystemState(globalResult);
                    if (enabled) {
                        String details = mode == WIFI ? "Wi-Fi「" + wifiResult.name + "」 · " + wifiResult.proxy.describe()
                                : (!ProxyState.isBlank(globalResult.pacUrl) ? "PAC · " + globalResult.pacUrl
                                : globalResult.host + ":" + globalResult.port + (ProxyState.isBlank(globalResult.exclusionList) ? "" : " · 排除：" + globalResult.exclusionList));
                        ProxyNotification.update(MainActivity.this, mode == WIFI ? "当前 Wi-Fi" : "系统全局", details);
                    } else ProxyNotification.remove(MainActivity.this);
                }
                updateControls();
            });
        });
    }

    private void updateControls() {
        boolean idle = !busy && !WRITING.get();
        scopePicker.setEnabled(idle);
        refreshButton.setEnabled(idle);
        boolean canApply = idle && readReady;
        enableButton.setEnabled(canApply); disableButton.setEnabled(canApply);
        enableButton.setAlpha(canApply ? 1f : 0.6f); disableButton.setAlpha(canApply ? 1f : 0.6f);
    }

    private void setStatus(String text, int foreground, int background) {
        status.setText(text);
        status.setTextColor(foreground);
        status.setBackground(rounded(background, 12));
    }

    private static String messageOf(Exception e) {
        String message = e.getMessage();
        return message == null || message.length() == 0 ? e.getClass().getSimpleName() : message;
    }

    private boolean isPresetId(int id) { return presetIndex(id) >= 0; }
    private int presetIndex(int id) {
        for (int i = 0; i < PRESET_IDS.length; i++) if (PRESET_IDS[i] == id) return i;
        return -1;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private GradientDrawable fieldBackground() {
        GradientDrawable drawable = rounded(Color.WHITE, 12);
        drawable.setStroke(dp(1), 0xffdce7e5);
        return drawable;
    }

    private int compareVersions(String left, String right) {
        String[] a = left.split("\\."), b = right.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length ? Integer.parseInt(a[i]) : 0;
            int y = i < b.length ? Integer.parseInt(b[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private void openProject(String address) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(address))); }
        catch (Exception e) { status.setText("无法打开项目页面"); }
    }

    private void checkForUpdate(Button button) {
        button.setEnabled(false);
        button.setText("正在检查…");
        worker.execute(() -> {
            String result;
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL("https://api.github.com/repos/175cc/WiFiProxyToggle/releases/latest").openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                int code = connection.getResponseCode();
                if (code != 200) throw new Exception("HTTP " + code);
                BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), "UTF-8"));
                StringBuilder json = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) json.append(line);
                reader.close(); connection.disconnect();
                JSONObject release = new JSONObject(json.toString());
                String tag = release.optString("tag_name", "").replaceFirst("^[vV]", "");
                String html = release.optString("html_url", GITHUB_REPO + "/releases/latest");
                if (tag.isEmpty()) throw new Exception("版本信息缺失");
                boolean newer = compareVersions(tag, CURRENT_VERSION) > 0;
                result = newer ? "发现 GitHub 新版本 " + tag + "，点击查看发布页下载" : "当前已是最新版本（" + CURRENT_VERSION + "）";
                final String releaseUrl = html;
                final String message = result;
                final String buttonText = newer ? "前往下载" : "项目地址";
                mainHandler.post(() -> {
                    button.setEnabled(true); button.setText("检查更新");
                    android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(MainActivity.this)
                            .setMessage(message).setPositiveButton(buttonText, (d, w) -> openProject(releaseUrl))
                            .setNegativeButton("关闭", null).create();
                    dialog.show();
                });
                return;
            } catch (Exception e) { result = "检查失败：" + e.getMessage(); }
            final String message = result;
            mainHandler.post(() -> { button.setEnabled(true); button.setText("检查更新"); new android.app.AlertDialog.Builder(MainActivity.this).setMessage(message).setPositiveButton("关闭", null).show(); });
        });
    }

    private TextView label(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private Button actionButton(String text, int background, int foreground) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(16);
        button.setTextColor(foreground);
        button.setAllCaps(false);
        button.setBackground(rounded(background, 12));
        try { button.getClass().getMethod("setElevation", float.class).invoke(button, (float)dp(2)); }
        catch (Exception ignored) { }
        return button;
    }

    private int dp(int value) {
        return (int)(value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override protected void onPause() {
        flushPendingInputSave();
        super.onPause();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        flushPendingInputSave();
        // Activity 重建不能中断已经提交的操作，新的读取会排在它之后。
        super.onDestroy();
    }

    private abstract static class SimpleTextWatcher implements TextWatcher {
        @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
        @Override public void onTextChanged(CharSequence s, int start, int before, int count) { changed(s); }
        @Override public void afterTextChanged(android.text.Editable editable) { }
        abstract void changed(CharSequence text);
    }
}
