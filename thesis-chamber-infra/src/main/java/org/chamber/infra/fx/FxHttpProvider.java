package org.chamber.infra.fx;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/** 030 单日 HTTP 汇率 Provider。默认关闭，避免本地启动或测试时访问外网。 */
@Component
public class FxHttpProvider {
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String urlTemplate;
    private final boolean enabled;

    public FxHttpProvider(RestTemplateBuilder builder,
                          ObjectMapper objectMapper,
                          @Value("${fx.http.url:https://currency.example.com/api}") String baseUrl,
                          @Value("${fx.http.url-template:}") String urlTemplate,
                          @Value("${fx.http.enabled:false}") boolean enabled) {
        this.restTemplate = builder
                .connectTimeout(Duration.ofSeconds(2))
                .readTimeout(Duration.ofSeconds(4))
                .build();
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl;
        this.urlTemplate = urlTemplate;
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }

    public Optional<BigDecimal> fetchRate(String providerKey, String currency, LocalDate rateDate) {
        if (!enabled) {
            throw new IllegalStateException("fx.http.enabled=false，未配置外部汇率源");
        }
        String key = providerKey == null || providerKey.isBlank() ? currency : providerKey;
        URI uri = buildUri(currency, key, rateDate);
        String body = restTemplate.getForObject(uri, String.class);
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode value = root.path("rates").path(key);
            if (value.isMissingNode() || value.isNull()) {
                value = root.path(rateDate.format(DateTimeFormatter.ISO_DATE)).path(key);
            }
            if (value.isMissingNode() || value.isNull()) {
                value = root.path(currency.toLowerCase(Locale.ROOT)).path("cny");
            }
            JsonNode responseDate = root.path("date");
            if (responseDate.isTextual() && !rateDate.toString().equals(responseDate.asText())) {
                throw new IllegalStateException("汇率源返回日期 " + responseDate.asText()
                        + "，请求日期为 " + rateDate);
            }
            if (isInvalid(value)) {
                return Optional.empty();
            }
            BigDecimal rate = new BigDecimal(value.asText());
            return rate.signum() > 0 ? Optional.of(rate) : Optional.empty();
        } catch (Exception e) {
            throw new IllegalStateException("解析汇率响应失败", e);
        }
    }

    private URI buildUri(String currency, String key, LocalDate rateDate) {
        if (urlTemplate != null && !urlTemplate.isBlank()) {
            String resolved = urlTemplate
                    .replace("{date}", rateDate.format(DateTimeFormatter.ISO_DATE))
                    .replace("{currency}", currency.toLowerCase(Locale.ROOT))
                    .replace("{symbol}", key);
            return URI.create(resolved);
        }
        return UriComponentsBuilder.fromHttpUrl(baseUrl)
                .queryParam("date", rateDate.format(DateTimeFormatter.ISO_DATE))
                .queryParam("symbols", key)
                .build(true)
                .toUri();
    }

    private static boolean isInvalid(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return true;
        }
        if (value.isNumber()) {
            return false;
        }
        return !(value.isTextual() && value.asText().matches("^\\d+(\\.\\d+)?$"));
    }
}
