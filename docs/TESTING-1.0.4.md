# Проверка 1.0.4

Сборка и тесты выполняются командами из README. Исторические базы в geodata/history нужны сравнительным тестам. Результаты проверок релизного APK и ограничения проверки на устройстве приведены в сопровождающем Weather-UMEDJON-v1.0.4-Report.txt.

Для повторного запуска автоматических проверок используйте `./gradlew testDebugUnitTest lintDebug assembleDebugAndroidTest`. Новые сценарии находятся в Forecast104Test и Behaviour104Test. Для инструментальных тестов на подключённом Android используется `./gradlew connectedDebugAndroidTest`.
