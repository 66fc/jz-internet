package com.jzteam.ledger;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.jzteam.ledger.net.AuthClient;
import com.jzteam.ledger.util.PasswordPolicy;
import com.jzteam.ledger.util.Prefs;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

/**
 * 登录 / 注册页。
 *
 * <p>账号走云端：注册和登录都请求自建服务端（{@link AuthClient}），
 * 成功后把服务端签发的令牌存本机；明文密码既不落盘也不写日志。
 * 令牌 30 天有效，期间没网也能进自己的账本。
 *
 * <p>没网时的老用户：如果本机还留着以前注册的本地账号，密码对得上就放行（离线登录），
 * 避免课堂演示没网络时被挡在门外。
 *
 * 报错按设计规范 §5「登录」就地显示在对应字段下方（TextInputLayout.setError），
 * 不再只弹 Toast —— Toast 一闪而过，用户看不到是哪个字段出的问题。
 */
public class LoginActivity extends AppCompatActivity {

    /** 与服务端一致：用户名 2~20 个字符 */
    private static final int USERNAME_MAX_LENGTH = 20;

    private TextInputLayout tilUsername;
    private TextInputLayout tilPassword;
    private TextInputEditText etUsername;
    private TextInputEditText etPassword;

    private Prefs prefs;
    private AuthClient authClient;
    /** 请求进行中，防止连点重复提交 */
    private boolean busy = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        authClient = new AuthClient(AuthClient.DEFAULT_BASE_URL);
        if (prefs.isLoggedIn()) {
            goHome();
            return;
        }
        setContentView(R.layout.activity_login);

        tilUsername = findViewById(R.id.til_username);
        tilPassword = findViewById(R.id.til_password);
        etUsername = findViewById(R.id.et_username);
        etPassword = findViewById(R.id.et_password);
        findViewById(R.id.btn_login).setOnClickListener(v -> doLogin());
        findViewById(R.id.btn_register).setOnClickListener(v -> doRegister());

        // 一开始输入就清掉该字段的报错，避免红字一直挂着
        etUsername.addTextChangedListener(clearErrorWatcher(tilUsername));
        etPassword.addTextChangedListener(clearErrorWatcher(tilPassword));
    }

    private String inputName() {
        return etUsername.getText() == null ? "" : etUsername.getText().toString().trim();
    }

    private String inputPwd() {
        return etPassword.getText() == null ? "" : etPassword.getText().toString();
    }

    /** 用户名、密码的基础校验，通过返回 true；不通过时把原因挂到对应字段下方 */
    private boolean checkInputs(String name, String pwd, boolean register) {
        clearErrors();
        boolean ok = true;
        if (TextUtils.isEmpty(name)) {
            tilUsername.setError(getString(R.string.login_error_username_empty));
            ok = false;
        } else if (name.length() < 2) {
            tilUsername.setError(getString(R.string.login_error_username_short));
            ok = false;
        } else if (name.length() > USERNAME_MAX_LENGTH) {
            tilUsername.setError(getString(R.string.login_error_username_long));
            ok = false;
        }
        if (TextUtils.isEmpty(pwd)) {
            tilPassword.setError(getString(R.string.login_error_password_empty));
            ok = false;
        } else if (register) {
            // 注册按服务端同一套强度规则先拦一遍，少跑一次注定失败的网络请求
            java.util.List<String> problems = PasswordPolicy.check(pwd, name);
            if (!problems.isEmpty()) {
                tilPassword.setError(getString(R.string.login_pass_weak,
                        TextUtils.join("；", problems)));
                ok = false;
            }
        }
        if (!ok) {
            // 焦点落到第一个出错的字段，省得用户自己找
            if (tilUsername.getError() != null) {
                etUsername.requestFocus();
            } else {
                etPassword.requestFocus();
            }
        }
        return ok;
    }

    private void doLogin() {
        final String name = inputName();
        final String pwd = inputPwd();
        if (busy || !checkInputs(name, pwd, false)) {
            return;
        }
        setBusy(true);
        new Thread(() -> {
            try {
                AuthClient.AuthResult r = authClient.login(name, pwd, prefs.getDeviceId());
                prefs.saveCloudSession(r.userId, r.username, r.token, r.expiresAt);
                runOnUiThread(() -> {
                    setBusy(false);
                    goHome();
                });
            } catch (AuthClient.AuthException e) {
                // 没网时退回本机账号：课堂演示、地铁里也能进自己的账本
                final boolean offlineOk = e.isNetworkError()
                        && prefs.login(name, pwd) == Prefs.Result.OK;
                runOnUiThread(() -> {
                    setBusy(false);
                    if (offlineOk) {
                        Toast.makeText(LoginActivity.this,
                                R.string.login_offline_success, Toast.LENGTH_LONG).show();
                        goHome();
                    } else if (e.isNetworkError()) {
                        tilPassword.setError(getString(R.string.login_error_network));
                        etPassword.requestFocus();
                    } else {
                        // 服务端不区分「没注册」和「密码错」，统一挂到密码字段，避免枚举账号
                        tilPassword.setError(e.getMessage());
                        etPassword.requestFocus();
                    }
                });
            }
        }, "cloud-login").start();
    }

    private void doRegister() {
        final String name = inputName();
        final String pwd = inputPwd();
        if (busy || !checkInputs(name, pwd, true)) {
            return;
        }
        setBusy(true);
        new Thread(() -> {
            try {
                AuthClient.AuthResult r = authClient.register(name, pwd, prefs.getDeviceId());
                prefs.saveCloudSession(r.userId, r.username, r.token, r.expiresAt);
                runOnUiThread(() -> {
                    setBusy(false);
                    Toast.makeText(LoginActivity.this,
                            R.string.login_toast_registered, Toast.LENGTH_SHORT).show();
                    goHome();
                });
            } catch (AuthClient.AuthException e) {
                runOnUiThread(() -> {
                    setBusy(false);
                    if (e.status == 409) {
                        // 用户名被占用：问题在用户名
                        tilUsername.setError(e.getMessage());
                        etUsername.requestFocus();
                    } else if (e.isNetworkError()) {
                        tilPassword.setError(getString(R.string.login_error_network));
                        etPassword.requestFocus();
                    } else {
                        tilPassword.setError(e.getMessage());
                        etPassword.requestFocus();
                    }
                });
            }
        }, "cloud-register").start();
    }

    /** 请求期间锁住两个按钮，避免连点发出多次请求 */
    private void setBusy(boolean value) {
        busy = value;
        findViewById(R.id.btn_login).setEnabled(!value);
        findViewById(R.id.btn_register).setEnabled(!value);
    }

    private void clearErrors() {
        tilUsername.setError(null);
        tilPassword.setError(null);
    }

    private TextWatcher clearErrorWatcher(TextInputLayout layout) {
        return new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                layout.setError(null);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        };
    }

    private void goHome() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
