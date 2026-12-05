package org.chamber.app.market;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.chamber.dao.market.MktProviderHealth;
import org.chamber.dao.market.MktProviderHealthMapper;
import org.chamber.infra.market.MarketDataProvider;

/** 076：调用 Provider 时记录最近成功、失败和延迟；首次未调用保持 UNKNOWN。 */
@Service
public class ProviderHealthService {
    private static final Logger log = LoggerFactory.getLogger(ProviderHealthService.class);
    private final MktProviderHealthMapper mapper;
    private final ObjectMapper objectMapper;

    public ProviderHealthService(MktProviderHealthMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    /** 初始化运行时摘要；重复启动不会覆盖已有健康状态。 */
    @Transactional
    public void ensureRegistered(MarketDataProvider provider) {
        String name = provider.getClass().getSimpleName();
        if (mapper.selectById(name) != null) {
            return;
        }
        MktProviderHealth row = new MktProviderHealth();
        row.setProvider(name);
        row.setCapabilities(writeCapabilities(provider));
        row.setStatus("UNKNOWN");
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException ignored) {
            // 并发启动已有注册行。
        }
    }

    @Transactional
    public void success(String provider, Set<String> capabilities, int latencyMs) {
        upsert(provider, capabilities, row -> {
            row.setStatus("UP");
            row.setLatencyMs(latencyMs);
            row.setLastOkAt(LocalDateTime.now());
        });
    }

    @Transactional
    public void failure(String provider, Set<String> capabilities, String error) {
        upsert(provider, capabilities, row -> {
            row.setStatus("DOWN");
            row.setLastErrorAt(LocalDateTime.now());
            row.setLastError(trim(error));
        });
    }

    private void upsert(String provider, Set<String> capabilities,
                        java.util.function.Consumer<MktProviderHealth> mutator) {
        MktProviderHealth row = mapper.selectById(provider);
        if (row == null) {
            row = new MktProviderHealth();
            row.setProvider(provider);
            row.setStatus("UNKNOWN");
        }
        row.setCapabilities(writeCapabilities(capabilities));
        mutator.accept(row);
        if (row.getUpdatedAt() == null) {
            mapper.insert(row);
        } else {
            mapper.updateById(row);
        }
    }

    private String writeCapabilities(MarketDataProvider provider) {
        return writeCapabilities(MarketDataProvider.capabilityNames(provider.capabilities()));
    }

    private String writeCapabilities(Set<String> capabilities) {
        try {
            return objectMapper.writeValueAsString(capabilities == null ? Set.of() : capabilities);
        } catch (Exception e) {
            return "[]";
        }
    }

    private String trim(String value) {
        if (value == null) {
            return null;
        }
        value = value.replaceAll("[\\r\\n]+", " ");
        return value.length() > 500 ? value.substring(0, 500) : value;
    }
}
