package org.chamber.app.dashboard;

import java.time.LocalDate;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 088：看板财务日是收益服务的单桶特例；共用同一归因实现。 */
@Service
public class PnlDetailService {
    private final ReturnsQueryService returnsQueryService;

    public PnlDetailService(ReturnsQueryService returnsQueryService) {
        this.returnsQueryService = returnsQueryService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(LocalDate date) {
        return returnsQueryService.attribution(date, date, "DAY", null, 200);
    }
}
