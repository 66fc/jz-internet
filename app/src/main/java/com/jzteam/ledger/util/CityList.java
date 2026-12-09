package com.jzteam.ledger.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 内置城市列表：名称 + 经纬度。
 *
 * <p>方案要求「手动选城市 + 免费天气 API」，不申请定位权限：
 * 城市由用户在这里选，拿到经纬度后直接喂给 Open-Meteo，省掉一次地理编码请求。
 * 列表只覆盖省会与主要城市，用户找不到的可以后续再加。
 */
public final class CityList {

    public static class City {
        public final String name;
        public final double lat;
        public final double lon;

        City(String name, double lat, double lon) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private static final List<City> ALL = new ArrayList<>();

    static {
        add("北京", 39.9042, 116.4074);
        add("上海", 31.2304, 121.4737);
        add("广州", 23.1291, 113.2644);
        add("深圳", 22.5431, 114.0579);
        add("杭州", 30.2741, 120.1551);
        add("成都", 30.5728, 104.0668);
        add("重庆", 29.5630, 106.5516);
        add("武汉", 30.5928, 114.3055);
        add("西安", 34.3416, 108.9398);
        add("南京", 32.0603, 118.7969);
        add("苏州", 31.2989, 120.5853);
        add("天津", 39.3434, 117.3616);
        add("长沙", 28.2282, 112.9388);
        add("郑州", 34.7466, 113.6253);
        add("青岛", 36.0671, 120.3826);
        add("厦门", 24.4798, 118.0894);
        add("福州", 26.0745, 119.2965);
        add("济南", 36.6512, 117.1201);
        add("合肥", 31.8206, 117.2272);
        add("昆明", 24.8801, 102.8329);
        add("贵阳", 26.6470, 106.6302);
        add("南宁", 22.8170, 108.3665);
        add("海口", 20.0440, 110.1999);
        add("沈阳", 41.8057, 123.4315);
        add("大连", 38.9140, 121.6147);
        add("哈尔滨", 45.8038, 126.5349);
        add("长春", 43.8171, 125.3235);
        add("太原", 37.8706, 112.5489);
        add("石家庄", 38.0428, 114.5149);
        add("兰州", 36.0611, 103.8343);
        add("乌鲁木齐", 43.8256, 87.6168);
        add("拉萨", 29.6525, 91.1721);
        add("呼和浩特", 40.8426, 111.7492);
        add("银川", 38.4872, 106.2309);
        add("西宁", 36.6171, 101.7782);
        add("南昌", 28.6820, 115.8579);
        add("肇庆", 23.0515, 112.4651);
        add("佛山", 23.0215, 113.1214);
        add("东莞", 23.0207, 113.7518);
        add("珠海", 22.2710, 113.5767);
        add("惠州", 23.1115, 114.4162);
        add("中山", 22.5170, 113.3928);
        add("汕头", 23.3541, 116.6820);
        add("湛江", 21.2707, 110.3594);
    }

    private static void add(String name, double lat, double lon) {
        ALL.add(new City(name, lat, lon));
    }

    private CityList() {
    }

    public static List<City> all() {
        return Collections.unmodifiableList(ALL);
    }

    /** 按名字找城市；找不到返回 null */
    public static City find(String name) {
        if (name == null) {
            return null;
        }
        for (City c : ALL) {
            if (c.name.equals(name.trim())) {
                return c;
            }
        }
        return null;
    }
}
