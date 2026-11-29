package hm02;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class Main {
    private static final String API_URL = "https://api.weather.yandex.ru/v2/forecast";
    private static final String KEY_HEADER = "X-Yandex-Weather-Key";
    private static final String KEY_ENV = "YANDEX_WEATHER_KEY";
    private static final String ENV_FILE = ".env";

    private static final double DEFAULT_LAT = 55.75;
    private static final double DEFAULT_LON = 37.62;
    private static final int DEFAULT_LIMIT = 7;

    private static String fetchForecast(String apiKey, double lat, double lon, int limit)
            throws IOException, InterruptedException {
        String url = String.format(Locale.ROOT, "%s?lat=%s&lon=%s&limit=%d", API_URL, lat, lon, limit);

        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header(KEY_HEADER, apiKey)
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("сервис вернул код " + response.statusCode() + ": " + response.body());
        }
        return response.body();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object value, String path) {
        if (!(value instanceof Map)) {
            throw new IllegalStateException("в ответе нет объекта " + path);
        }
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asArray(Object value, String path) {
        if (!(value instanceof List)) {
            throw new IllegalStateException("в ответе нет массива " + path);
        }
        return (List<Object>) value;
    }

    private static double asNumber(Object value, String path) {
        if (!(value instanceof Number)) {
            throw new IllegalStateException("в ответе нет числа " + path);
        }
        return ((Number) value).doubleValue();
    }

    private static double extractCurrentTemp(Map<String, Object> root) {
        Map<String, Object> fact = asObject(root.get("fact"), "fact");
        return asNumber(fact.get("temp"), "fact.temp");
    }

    private static double calculateAverageTemp(Map<String, Object> root, int limit) {
        List<Object> forecasts = asArray(root.get("forecasts"), "forecasts");
        int days = Math.min(limit, forecasts.size());
        if (days == 0) {
            throw new IllegalStateException("массив forecasts пуст");
        }

        double sum = 0;
        for (int i = 0; i < days; i++) {
            String path = "forecasts[" + i + "]";
            Map<String, Object> forecast = asObject(forecasts.get(i), path);
            Map<String, Object> parts = asObject(forecast.get("parts"), path + ".parts");
            Map<String, Object> day = asObject(parts.get("day"), path + ".parts.day");
            sum += asNumber(day.get("temp_avg"), path + ".parts.day.temp_avg");
        }
        return sum / days;
    }

    private static String formatNumber(double value) {
        if (value == Math.rint(value)) {
            return String.valueOf((long) value);
        }
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String readKeyFromEnvFile() {
        Path envFile = Path.of(ENV_FILE);
        if (!Files.isRegularFile(envFile)) {
            return null;
        }
        try {
            for (String line : Files.readAllLines(envFile, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int eq = trimmed.indexOf('=');
                if (eq > 0 && trimmed.substring(0, eq).trim().equals(KEY_ENV)) {
                    String value = trimmed.substring(eq + 1).trim();
                    if (value.length() >= 2 && (value.startsWith("\"") && value.endsWith("\"")
                            || value.startsWith("'") && value.endsWith("'"))) {
                        value = value.substring(1, value.length() - 1);
                    }
                    return value;
                }
            }
        } catch (IOException e) {
            System.out.println("Не удалось прочитать " + ENV_FILE + ": " + e.getMessage());
        }
        return null;
    }

    private static String resolveApiKey() {
        String apiKey = System.getenv(KEY_ENV);
        if (apiKey != null && !apiKey.isBlank()) {
            return apiKey;
        }
        return readKeyFromEnvFile();
    }

    public static void main(String[] args) {
        String apiKey = resolveApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            System.out.println("Ошибка: не задан ключ API. Укажите " + KEY_ENV + " в файле " + ENV_FILE
                    + " или в переменной окружения");
            return;
        }

        double lat;
        double lon;
        int limit;
        try {
            lat = args.length > 0 ? Double.parseDouble(args[0]) : DEFAULT_LAT;
            lon = args.length > 1 ? Double.parseDouble(args[1]) : DEFAULT_LON;
            limit = args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_LIMIT;
        } catch (NumberFormatException e) {
            System.out.println("Ошибка: аргументы должны быть числами: <lat> <lon> <limit>");
            return;
        }
        if (limit < 1) {
            System.out.println("Ошибка: limit должен быть положительным числом");
            return;
        }

        try {
            String body = fetchForecast(apiKey, lat, lon, limit);

            System.out.println("Полный ответ сервиса:");
            System.out.println(body);
            System.out.println();

            Map<String, Object> root = asObject(JsonParser.parse(body), "корневой");
            double currentTemp = extractCurrentTemp(root);
            double averageTemp = calculateAverageTemp(root, limit);
            int days = Math.min(limit, asArray(root.get("forecasts"), "forecasts").size());

            System.out.println("Текущая температура (fact.temp): " + formatNumber(currentTemp) + " °C");
            System.out.println("Средняя температура за " + days + " сут. (forecasts[*].parts.day.temp_avg): "
                    + formatNumber(averageTemp) + " °C");
        } catch (IOException e) {
            System.out.println("Ошибка запроса: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.out.println("Запрос прерван");
        } catch (IllegalArgumentException | IllegalStateException e) {
            System.out.println("Ошибка обработки ответа: " + e.getMessage());
        }
    }
}
