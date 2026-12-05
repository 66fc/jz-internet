package com.jzteam.ledger;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.jzteam.ledger.util.Prefs;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

/**
 * 登录 / 注册页。
 *
 * 账号保存在本机 SharedPreferences：注册时生成随机盐并只存密码哈希，
 * 登录时用同样算法比对。明文密码既不落盘也不写日志。
 *
 * 报错按设计规范 §5「登录」就地显示在对应字段下方（TextInputLayout.setError），
 * 不再只弹 Toast —— Toast 一闪而过，用户看不到是哪个字段出的问题。
 */
public class LoginActivity extends AppCompatActivity {

    /** 密码长度下限：4 位太弱（纯数字只有一万种组合），提到 6 位 */
    private static final int MIN_PASSWORD_LENGTH = 6;

    private TextInputLayout tilUsername;
    private TextInputLayout tilPassword;
    private TextInputEditText etUsername;
    private TextInputEditText etPassword;

    private Prefs prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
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
    private boolean checkInputs(String name, String pwd) {
        clearErrors();
        boolean ok = true;
        if (TextUtils.isEmpty(name)) {
            tilUsername.setError(getString(R.string.login_error_username_empty));
            ok = false;
        } else if (name.length() < 2) {
            tilUsername.setError(getString(R.string.login_error_username_short));
            ok = false;
        }
        if (TextUtils.isEmpty(pwd)) {
            tilPassword.setError(getString(R.string.login_error_password_empty));
            ok = false;
        } else if (pwd.length() < MIN_PASSWORD_LENGTH) {
            // 密码至少 6 位：原来只要 4 位，4 位纯数字只有一万种组合，
            // 就算哈希换成 PBKDF2 也挡不住穷举——强度下限得一起提上来
            tilPassword.setError(getString(R.string.login_error_password));
            ok = false;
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
        String name = inputName();
        String pwd = inputPwd();
        if (!checkInputs(name, pwd)) {
            return;
        }
        Prefs.Result result = prefs.login(name, pwd);
        switch (result) {
            case OK:
                goHome();
                break;
            case NO_SUCH_USER:
                // 账号不存在：问题在用户名字段
                tilUsername.setError(getString(R.string.login_error_no_user));
                etUsername.requestFocus();
                break;
            case WRONG_PASSWORD:
                tilPassword.setError(getString(R.string.login_error_wrong_password));
                etPassword.requestFocus();
                break;
            default:
                break;
        }
    }

    private void doRegister() {
        String name = inputName();
        String pwd = inputPwd();
        if (!checkInputs(name, pwd)) {
            return;
        }
        Prefs.Result result = prefs.register(name, pwd);
        if (result == Prefs.Result.USER_EXISTS) {
            tilUsername.setError(getString(R.string.login_error_user_exists));
            etUsername.requestFocus();
            return;
        }
        // 成功是唯一还值得用 Toast 的场景：它不是错误，且下一步就是跳走
        Toast.makeText(this, R.string.login_toast_registered, Toast.LENGTH_SHORT).show();
        goHome();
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
