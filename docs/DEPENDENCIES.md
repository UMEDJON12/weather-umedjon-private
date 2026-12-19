# Зафиксированные зависимости

| Зависимость | Версия | Назначение / лицензия |
|---|---|---|
| Android Gradle Plugin | 8.10.1 | Сборка / Apache-2.0 |
| Gradle Wrapper | 8.13 | Сборка / Apache-2.0 |
| Kotlin Android | 2.1.21 | Язык / Apache-2.0 |
| AndroidX core-ktx | 1.16.0 | Совместимость / Apache-2.0 |
| AppCompat | 1.7.1 | Темы и Activity / Apache-2.0 |
| Material Components | 1.12.0 | Material 3 Views / Apache-2.0 |
| Lifecycle ViewModel/runtime | 2.9.1 | Состояние и жизненный цикл / Apache-2.0 |
| RecyclerView | 1.4.0 | Доступная библиотека списков (транзитивно также Material) / Apache-2.0 |
| WorkManager runtime-ktx | 2.10.1 | Фоновые задачи / Apache-2.0 |
| Coroutines Android | 1.10.2 | Асинхронная работа / Apache-2.0 |
| OkHttp / Okio | 4.12.0 / транзитивная версия | HTTPS / Apache-2.0 |
| desugar_jdk_libs | 2.1.5 | java.time на API 24 / GPL-2.0 с Classpath Exception |
| Robolectric (только тесты) | 4.17 | Проверки Android API 24 и 36 на JVM / MIT |
| JUnit | 4.13.2 | Модульные тесты / EPL-1.0 |
| org.json (только JVM tests) | 20240303 | JSON для JVM-тестов; Android использует системный JSON / JSON license |
| AndroidX Test runner / rules / JUnit extension | 1.6.2 / 1.6.1 / 1.2.1 | Инструментальные тесты / Apache-2.0 |
| MockWebServer / coroutines-test (только тесты) | 4.12.0 / 1.10.2 | Тестовые инструменты / Apache-2.0 |
| apksig | 8.10.1 | Проверка цифровой подписи APK / Apache-2.0, Android Open Source Project |

Зависимости выбраны совместимыми с compileSdk 36 и API 24; наличие более новых версий не означает обязательность обновления перед проверкой совместимости. Полное дерево получайте командой `./gradlew :app:dependencies`. В release APK включаются стандартные META-INF notices доступных библиотек, исходные лицензии поставщиков данных перечислены в DATA-LICENSES.md. Рекламных, аналитических и Firebase SDK нет.

В версии 1.0.4 добавлен AndroidX SwipeRefreshLayout 1.2.0, лицензия Apache 2.0. Погодные значки и фон реализованы нативным Android Canvas.

