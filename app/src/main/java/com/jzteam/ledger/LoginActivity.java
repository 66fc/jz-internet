package com.jzteam.ledger;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.jzteam.ledger.util.Prefs;

/**
 * 登录 / 注册页（方案 A 极简留白单按钮切换模式）。
 *
 * 账号保存在本机 SharedPreferences：注册时生成随机盐并只存密码哈希，
 * 登录时用同样算法比对。明文密码既不落盘也不写日志。
 */
public class LoginActivity extends AppCompatActivity {

    /** 密码长度下限：4 位太弱（纯数字只有一万种组合），提到 6 位 */
    private static final int MIN_PASSWORD_LENGTH = 6;

    private EditText etUsername;
    private EditText etPassword;
    private ImageButton btnTogglePwd;
    private MaterialButton btnSubmit;
    private TextView tvSwitchMode;

    private Prefs prefs;
    private boolean isRegisterMode = false;
    private boolean showPassword = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        if (prefs.isLoggedIn()) {
            goHome();
            return;
        }
        setContentView(R.layout.activity_login);

        etUsername = findViewById(R.id.et_username);
        etPassword = findViewById(R.id.et_password);
        btnTogglePwd = findViewById(R.id.btn_toggle_pwd);
        btnSubmit = findViewById(R.id.btn_submit);
        tvSwitchMode = findViewById(R.id.tv_switch_mode);

        btnTogglePwd.setOnClickListener(v -> togglePasswordVisibility());
        btnSubmit.setOnClickListener(v -> {
            if (isRegisterMode) {
                doRegister();
            } else {
                doLogin();
            }
        });
        tvSwitchMode.setOnClickListener(v -> {
            isRegisterMode = !isRegisterMode;
            renderMode();
        });
        renderMode();
    }

    private void renderMode() {
        btnSubmit.setText(isRegisterMode ? R.string.login_action_register : R.string.login_action);
        tvSwitchMode.setText(isRegisterMode
                ? R.string.login_switch_to_login
                : R.string.login_switch_to_register);
    }

    private void togglePasswordVisibility() {
        showPassword = !showPassword;
        int cursor = etPassword.getSelectionEnd();
        etPassword.setTransformationMethod(showPassword
                ? HideReturnsTransformationMethod.getInstance()
                : PasswordTransformationMethod.getInstance());
        if (cursor >= 0) {
            etPassword.setSelection(cursor);
        }
        btnTogglePwd.setImageResource(showPassword ? R.drawable.ic_visibility : R.drawable.ic_visibility_off);
    }

    private String inputName() {
        return etUsername.getText() == null ? "" : etUsername.getText().toString().trim();
    }

    private String inputPwd() {
        return etPassword.getText() == null ? "" : etPassword.getText().toString();
    }

    /** 用户名、密码的基础校验，通过返回 true */
    private boolean checkInputs(String name, String pwd) {
        if (TextUtils.isEmpty(name) || TextUtils.isEmpty(pwd)) {
            toast(R.string.login_error_empty);
            return false;
        }
        if (name.length() < 2) {
            toast(R.string.login_error_username_short);
            return false;
        }
        // 密码至少 6 位：原来只要 4 位，4 位纯数字只有一万种组合，
        // 就算哈希换成 PBKDF2 也挡不住穷举——强度下限得一起提上来
        if (pwd.length() < MIN_PASSWORD_LENGTH) {
            toast(R.string.login_error_password);
            return false;
        }
        return true;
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
                toast(R.string.login_error_no_user);
                break;
            case WRONG_PASSWORD:
                toast(R.string.login_error_wrong_password);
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
            toast(R.string.login_error_user_exists);
            return;
        }
        toast(R.string.login_toast_registered);
        goHome();
    }

    private void toast(int resId) {
        Toast.makeText(this, resId, Toast.LENGTH_SHORT).show();
    }

    private void goHome() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
