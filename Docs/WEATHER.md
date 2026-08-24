# 天气模块说明

## 查询流程

1. `IntentRecognizer` 识别天气、气温、温度、下雨等表达，并提取可能的地点。
2. 用户没有提供地点时，机器人询问城市，并在 2 分钟内将下一条文字视为地点补充。
3. 心知天气作为主服务，优先使用中文城市名查询实时天气。
4. 输入包含区县时，候选地点按“所属城市 → 去掉行政后缀的城市名 → 原始地址”查询。例如“常州市新北区”会优先查询“常州市”。
5. 心知天气调用失败时，使用 Open-Meteo Geocoding 获取经纬度，再调用 WeatherAPI.com 作为备用。

心知天气对中国城市覆盖更完整，可以直接查询宣城、杭州等城市；备用链路避免单个服务临时故障导致整个天气模块不可用。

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
SENIVERSE_API_KEY=<your Seniverse key>
WEATHER_API_KEY=<your WeatherAPI.com key>
```

单独验证天气接口：

```bash
mvn -q compile exec:java \
  -Dexec.mainClass=com.github.wechat.ilink.bot.WeatherSmokeTest \
  -Dexec.args='常州市新北区'
```

主服务使用[心知天气 API](https://www.seniverse.com/docs/)，备用链路使用 [Open-Meteo Geocoding](https://open-meteo.com/en/docs/geocoding-api) 和 [WeatherAPI.com](https://www.weatherapi.com/docs/)。

## 未采用的示例工程

项目外的 `天气/j14-8-4-1` 仅作为接口参考保留。当前主工程复用了它选择的心知天气服务，没有复制其 Java 8 结构、旧依赖、硬编码密钥和 URL 拼接方式。
