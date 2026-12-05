package com.example.myapplication;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.myapplication.util.Prefs;
import com.google.android.material.textfield.TextInputEditText;

/**
 * 登录 / 注册页：账号信息只存 SharedPreferences，不联网。
 * 首次输入的用户名直接创建本地账号（作业演示够用）。
 */
public class LoginActivity extends AppCompatActivity {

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

        etUsername = findViewById(R.id.et_username);
        etPassword = findViewById(R.id.et_password);
        findViewById(R.id.btn_login).setOnClickListener(v -> doLogin());
    }

    private void doLogin() {
        String name = etUsername.getText() == null ? "" : etUsername.getText().toString().trim();
        String pwd = etPassword.getText() == null ? "" : etPassword.getText().toString().trim();

        if (TextUtils.isEmpty(name) || TextUtils.isEmpty(pwd)) {
            Toast.makeText(this, R.string.login_error_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        if (pwd.length() < 4) {
            Toast.makeText(this, R.string.login_error_password, Toast.LENGTH_SHORT).show();
            return;
        }
        prefs.saveLogin(name);
        goHome();
    }

    private void goHome() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
