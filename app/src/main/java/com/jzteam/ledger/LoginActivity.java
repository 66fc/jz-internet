package com.jzteam.ledger;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.jzteam.ledger.net.AuthClient;
import com.jzteam.ledger.util.PasswordPolicy;
import com.jzteam.ledger.util.PhoneUtil;
import com.jzteam.ledger.util.Prefs;

import java.util.List;

/**
 * 登录 / 注册 / 找回密码页。
 *
 * <p>账号走云端：注册和登录都请求自建服务端（{@link AuthClient}），
 * 成功后把服务端签发的令牌存本机；明文密码既不落盘也不写日志。
 * 令牌 30 天有效，期间没网也能进自己的账本。
 *
 * <p>注册和找回都在底部弹层里完成，不另开页面：
 * 注册多收一个手机号（忘记密码时的核对凭据，服务端加密入库、任何界面都不回显）；
 * 找回密码是「用户名 + 手机号 + 新密码」，核对一致就重置，没有短信通道。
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
        setContentView(R.layout.activity_login);

        tilUsername = findViewById(R.id.til_username);
        tilPassword = findViewById(R.id.til_password);
        etUsername = findViewById(R.id.et_username);
        etPassword = findViewById(R.id.et_password);
        findViewById(R.id.btn_login).setOnClickListener(v -> doLogin());
        findViewById(R.id.btn_register).setOnClickListener(v -> showRegisterSheet());
        findViewById(R.id.tv_forgot).setOnClickListener(v -> showForgotSheet());

        // 一开始输入就清掉该字段的报错，避免红字一直挂着
        etUsername.addTextChangedListener(clearErrorWatcher(tilUsername));
        etPassword.addTextChangedListener(clearErrorWatcher(tilPassword));

        // 放在 setContentView 之后：归属不一致时要弹提示并留在登录页，
        // 不能在还没加载登录布局时直接 return，否则弹窗关闭后是空白页。
        if (prefs.isLoggedIn()) {
            goHome();
        }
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
            tilUsername.setError(getString(R.string.login_error_account_empty));
            ok = false;
        } else if (name.length() < 2) {
            tilUsername.setError(getString(R.string.login_error_account_short));
            ok = false;
        } else if (name.length() > USERNAME_MAX_LENGTH) {
            tilUsername.setError(getString(R.string.login_error_account_long));
            ok = false;
        }
        if (TextUtils.isEmpty(pwd)) {
            tilPassword.setError(getString(R.string.login_error_password_empty));
            ok = false;
        } else if (register) {
            // 注册按服务端同一套强度规则先拦一遍，少跑一次注定失败的网络请求
            List<String> problems = PasswordPolicy.check(pwd, name);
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

    // ==================== 注册 ====================

    /**
     * 注册弹层：用户名 / 密码 / 手机号。
     *
     * <p>手机号是「忘记密码」时唯一的自助凭据，所以这里做成必填；
     * 但服务端仍然允许为空（老版本客户端不传），只是那种账号忘了密码只能找管理员。
     */
    private void showRegisterSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_register, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        TextInputLayout tilName = view.findViewById(R.id.til_reg_username);
        TextInputLayout tilPwd = view.findViewById(R.id.til_reg_password);
        TextInputLayout tilPhone = view.findViewById(R.id.til_reg_phone);
        EditText etName = view.findViewById(R.id.et_reg_username);
        EditText etPwd = view.findViewById(R.id.et_reg_password);
        EditText etPhone = view.findViewById(R.id.et_reg_phone);
        MaterialButton submit = view.findViewById(R.id.btn_reg_submit);

        view.findViewById(R.id.tv_reg_back).setOnClickListener(v -> dialog.dismiss());

        etName.addTextChangedListener(new SimpleWatcher(() -> tilName.setError(null)));
        etPwd.addTextChangedListener(new SimpleWatcher(() -> tilPwd.setError(null)));
        etPhone.addTextChangedListener(new SimpleWatcher(() -> tilPhone.setError(null)));

        etPhone.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.performClick();
                return true;
            }
            return false;
        });

        submit.setOnClickListener(v -> {
            tilName.setError(null);
            tilPwd.setError(null);
            tilPhone.setError(null);

            final String name = textOf(etName).trim();
            final String pwd = textOf(etPwd);
            final String phone = PhoneUtil.normalize(textOf(etPhone));

            if (name.isEmpty()) {
                tilName.setError(getString(R.string.login_error_username_empty));
                etName.requestFocus();
                return;
            }
            if (name.length() < 2) {
                tilName.setError(getString(R.string.login_error_username_short));
                etName.requestFocus();
                return;
            }
            if (name.length() > USERNAME_MAX_LENGTH) {
                tilName.setError(getString(R.string.login_error_username_long));
                etName.requestFocus();
                return;
            }
            List<String> problems = PasswordPolicy.check(pwd, name);
            if (!problems.isEmpty()) {
                tilPwd.setError(getString(R.string.login_pass_weak,
                        TextUtils.join("；", problems)));
                etPwd.requestFocus();
                return;
            }
            if (phone.isEmpty()) {
                tilPhone.setError(getString(R.string.phone_empty));
                etPhone.requestFocus();
                return;
            }
            if (!PhoneUtil.isValid(phone)) {
                tilPhone.setError(getString(R.string.phone_invalid));
                etPhone.requestFocus();
                return;
            }

            hideKeyboard(v);
            submit.setEnabled(false);
            submit.setText(R.string.pwd_changing);
            new Thread(() -> {
                try {
                    AuthClient.AuthResult r = authClient.register(name, pwd, phone, prefs.getDeviceId());
                    prefs.saveCloudSession(r.userId, r.username, r.token, r.expiresAt);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        dialog.dismiss();
                        Toast.makeText(LoginActivity.this,
                                R.string.login_toast_registered, Toast.LENGTH_SHORT).show();
                        goHome();
                    });
                } catch (AuthClient.AuthException e) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        submit.setEnabled(true);
                        submit.setText(R.string.reg_submit);
                        String msg = e.getMessage() == null ? "" : e.getMessage();
                        if (e.isNetworkError()) {
                            tilPwd.setError(getString(R.string.login_error_network));
                        } else if (e.status == 409 || msg.contains("用户名")) {
                            tilName.setError(msg);
                            etName.requestFocus();
                        } else if (msg.contains("手机号")) {
                            tilPhone.setError(msg);
                            etPhone.requestFocus();
                        } else {
                            tilPwd.setError(msg);
                            etPwd.requestFocus();
                        }
                    });
                }
            }, "cloud-register").start();
        });

        dialog.show();
        if (etUsername.getText() != null && etUsername.getText().length() > 0) {
            // 用户已经在登录页打了用户名，顺手带过来
            etName.setText(etUsername.getText().toString().trim());
            etName.setSelection(etName.getText().length());
            etPwd.requestFocus();
        } else {
            etName.requestFocus();
        }
    }

    // ==================== 找回密码 ====================

    /**
     * 忘记密码弹层：用户名 + 注册手机号 + 新密码。
     *
     * <p>没有短信通道，所以比的是「手机号本身」。服务端失败只回一句
     * 「用户名或手机号不对」，不告诉调用方是账号不存在还是号码错。
     */
    private void showForgotSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_forgot_password, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        TextInputLayout tilName = view.findViewById(R.id.til_fp_username);
        TextInputLayout tilPhone = view.findViewById(R.id.til_fp_phone);
        TextInputLayout tilNew = view.findViewById(R.id.til_fp_new);
        TextInputLayout tilConfirm = view.findViewById(R.id.til_fp_confirm);
        EditText etName = view.findViewById(R.id.et_fp_username);
        EditText etPhone = view.findViewById(R.id.et_fp_phone);
        EditText etNew = view.findViewById(R.id.et_fp_new);
        EditText etConfirm = view.findViewById(R.id.et_fp_confirm);
        MaterialButton submit = view.findViewById(R.id.btn_fp_submit);
        MaterialButton cancel = view.findViewById(R.id.btn_fp_cancel);

        cancel.setOnClickListener(v -> dialog.dismiss());

        etName.addTextChangedListener(new SimpleWatcher(() -> tilName.setError(null)));
        etPhone.addTextChangedListener(new SimpleWatcher(() -> tilPhone.setError(null)));
        etNew.addTextChangedListener(new SimpleWatcher(() -> {
            tilNew.setError(null);
            tilConfirm.setError(null);
        }));
        etConfirm.addTextChangedListener(new SimpleWatcher(() -> {
            if (textOf(etConfirm).equals(textOf(etNew))) {
                tilConfirm.setError(null);
            }
        }));
        etConfirm.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.performClick();
                return true;
            }
            return false;
        });

        submit.setOnClickListener(v -> {
            tilName.setError(null);
            tilPhone.setError(null);
            tilNew.setError(null);
            tilConfirm.setError(null);

            final String name = textOf(etName).trim();
            final String phone = PhoneUtil.normalize(textOf(etPhone));
            final String newPwd = textOf(etNew);
            final String again = textOf(etConfirm);

            if (name.isEmpty()) {
                tilName.setError(getString(R.string.login_error_username_empty));
                etName.requestFocus();
                return;
            }
            if (phone.isEmpty()) {
                tilPhone.setError(getString(R.string.phone_empty));
                etPhone.requestFocus();
                return;
            }
            if (!PhoneUtil.isValid(phone)) {
                tilPhone.setError(getString(R.string.phone_invalid));
                etPhone.requestFocus();
                return;
            }
            if (newPwd.isEmpty()) {
                tilNew.setError(getString(R.string.pwd_empty_new));
                etNew.requestFocus();
                return;
            }
            List<String> problems = PasswordPolicy.check(newPwd, name);
            if (!problems.isEmpty()) {
                tilNew.setError(problems.get(0));
                etNew.requestFocus();
                return;
            }
            if (!newPwd.equals(again)) {
                tilConfirm.setError(getString(R.string.pwd_mismatch));
                etConfirm.requestFocus();
                return;
            }

            hideKeyboard(v);
            submit.setEnabled(false);
            cancel.setEnabled(false);
            submit.setText(R.string.forgot_resetting);
            new Thread(() -> {
                try {
                    authClient.resetByPhone(name, phone, newPwd);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        dialog.dismiss();
                        etUsername.setText(name);
                        etPassword.setText("");
                        tilPassword.setError(null);
                        Toast.makeText(LoginActivity.this,
                                R.string.forgot_ok, Toast.LENGTH_LONG).show();
                        etPassword.requestFocus();
                    });
                } catch (AuthClient.AuthException e) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        submit.setEnabled(true);
                        cancel.setEnabled(true);
                        submit.setText(R.string.forgot_action);
                        String msg = e.getMessage() == null ? "" : e.getMessage();
                        if (e.isNetworkError()) {
                            tilPhone.setError(getString(R.string.login_error_network));
                        } else if (e.status == 401 || msg.contains("手机号")) {
                            // 统一挂在手机号上：不额外指认「用户名存在但号码错」
                            tilPhone.setError(msg);
                            etPhone.requestFocus();
                        } else if (msg.contains("密码")) {
                            tilNew.setError(msg);
                            etNew.requestFocus();
                        } else {
                            Toast.makeText(LoginActivity.this,
                                    getString(R.string.forgot_fail, msg), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }, "cloud-reset").start();
        });

        dialog.show();
        if (!inputName().isEmpty()) {
            etName.setText(inputName());
            etPhone.requestFocus();
        } else {
            etName.requestFocus();
        }
    }

    // ==================== 公用 ====================

    private static String textOf(EditText et) {
        return et.getText() == null ? "" : et.getText().toString();
    }

    private void hideKeyboard(View anchor) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(anchor.getWindowToken(), 0);
        }
    }

    /**
     * 底部弹层圆角：内容布局自己有 24dp 圆角，但 BottomSheetDialog 外层还套着一块方角白底，
     * 而且 show() 之后主题会再套一次，只能等显示完成再把外层背景换成同样的圆角背景。
     */
    private void makeSheetTransparent(BottomSheetDialog dialog, View contentView) {
        final View sheet = (View) contentView.getParent();
        sheet.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        dialog.setOnShowListener(d -> sheet.setBackgroundResource(R.drawable.bg_bottom_sheet));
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

    /** 只关心「内容变了」，用来清掉过期报错 */
    private static class SimpleWatcher implements TextWatcher {
        private final Runnable action;

        SimpleWatcher(Runnable action) {
            this.action = action;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            action.run();
        }
    }

    private void goHome() {
        if (!prefs.canAccessLocalLedger()) {
            // 首页会读本地账单：归属不一致时不能只拦同步，必须在这里就挡住。
            prefs.logout();
            new AlertDialog.Builder(this)
                    .setTitle(R.string.ledger_owner_blocked_title)
                    .setMessage(R.string.ledger_owner_blocked_message)
                    .setCancelable(false)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        // v2.1 起主界面换成 Compose 四 tab 外壳；旧 MainActivity（XML 版）不再作为入口，
        // 留作回滚备用，manifest 里仍是 exported=false，没有任何跳转指向它。
        startActivity(new Intent(this, com.jzteam.ledger.ui.home.HomeActivity.class));
        finish();
    }
}
