@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.jzteam.ledger.ui.city

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jzteam.ledger.net.WeatherFetcher
import com.jzteam.ledger.sync.SyncManager
import com.jzteam.ledger.ui.theme.LedgerTheme
import com.jzteam.ledger.util.CityList
import com.jzteam.ledger.util.Prefs
import java.util.concurrent.Executors

/**
 * 手动选城市。
 *
 * 天气用的是 Open-Meteo 免密钥接口，只需要经纬度；这里内置了主要城市，
 * 用户选中后写进 settings（跟着云同步走），别的设备同步后也用同一个城市。
 * 全程不申请定位权限。
 */
class CityPickerActivity : ComponentActivity() {

    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val current = prefs.weatherCityName ?: ""
        setContent {
            LedgerTheme(darkTheme = isSystemInDarkTheme()) {
                var query by remember { mutableStateOf("") }
                var selected by remember { mutableStateOf(current) }
                val all = remember { CityList.all() }
                val filtered = remember(query, all) {
                    val q = query.trim()
                    if (q.isEmpty()) all else all.filter { it.name.contains(q) }
                }

                // 用 Surface 托底：Column + background 不提供 LocalContentColor，
                // 没写 color 的 Text 会回落成黑色，深色模式下整页看不见
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxSize()
                ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "选择城市", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "关闭",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { finish() }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("搜索城市") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "天气只影响首页头图和小满说的话，不会申请定位权限。",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))

                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 14.dp)
                                    .clickable {
                                        prefs.setWeatherCity("", Double.NaN, Double.NaN)
                                        selected = ""
                                        finish()
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "不显示天气（清除城市）",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        items(filtered) { city ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 14.dp)
                                    .clickable {
                                        prefs.setWeatherCity(city.name, city.lat, city.lon)
                                        selected = city.name
                                        refreshWeather()
                                        finish()
                                    },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = city.name, style = MaterialTheme.typography.bodyLarge)
                                if (city.name == selected) {
                                    Text(
                                        text = "当前",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
                }
            }
        }
    }

    /** 换城市后立刻拉一次天气，首页就不用等 30 分钟缓存过期 */
    private fun refreshWeather() {
        io.execute {
            WeatherFetcher.refresh(applicationContext)
            SyncManager.get(applicationContext).requestSync()
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }
}
