# 天气模块说明

## 查询流程

1. `IntentRecognizer` 识别天气、气温、温度、下雨等表达，并提取可能的地点。
2. 用户没有提供地点时，机器人询问城市，并在 2 分钟内将下一条文字视为地点补充。
3. Open-Meteo Geocoding 将地点转换为 WGS84 经纬度；中文地点强制限定为中国。
4. 区县无法命中时，候选地点按“原始地址 → 所属城市 → 去掉行政后缀的城市名”回退。
5. WeatherAPI.com 根据经纬度返回当前天气。

这种两阶段查询避免 WeatherAPI 将相似的中文地名匹配到其他国家。

## 可用表达

```text
北京今天天气怎么样？
你好，今天天气如何？
常州市新北区
那苏州市的天气呢？
上海会下雨吗？
```

## 配置与验证

真实密钥写在 Git 忽略的 `.env` 中：

```text
WEATHER_API_KEY=<your WeatherAPI.com key>
```

单独验证天气接口：

```bash
mvn -q compile exec:java \
  -Dexec.mainClass=com.github.wechat.ilink.bot.WeatherSmokeTest \
  -Dexec.args='常州市新北区'
```

地点解析使用 [Open-Meteo Geocoding](https://open-meteo.com/en/docs/geocoding-api)，天气数据使用 [WeatherAPI.com](https://www.weatherapi.com/docs/)。

## 未采用的示例工程

项目外的 `天气/j14-8-4-1` 仅作为学习材料保留。该工程使用 Java 8、OkHttp 4.1.0、Fastjson 1.2.62，并在源码中硬编码服务密钥；其接口直接拼接 URL，也没有中国地点校验、超时反馈或微信多轮路由，因此不合入当前主工程。
