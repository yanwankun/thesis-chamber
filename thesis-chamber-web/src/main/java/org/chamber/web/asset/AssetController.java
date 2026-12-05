package org.chamber.web.asset;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.chamber.app.asset.dto.AssetCreateRequest;
import org.chamber.app.asset.dto.AssetResponse;
import org.chamber.app.asset.dto.AssetUpdateRequest;
import org.chamber.app.asset.dto.CatalogOrderRequest;
import org.chamber.app.asset.dto.CatalogResponse;
import org.chamber.app.asset.dto.DictionaryViewResponse;
import org.chamber.infra.security.AuthenticatedUser;
import org.chamber.web.web.ApiResponse;
import org.chamber.app.web.BizCode;
import org.chamber.app.web.BizException;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.chamber.app.asset.AssetQueryService;
import org.chamber.app.asset.AssetService;
import org.chamber.app.asset.CatalogService;

/** 023～026 资产维护与目录。 */
@RestController
@RequestMapping
public class AssetController {
    private final AssetService assetService;
    private final CatalogService catalogService;
    private final AssetQueryService assetQueryService;

    public AssetController(AssetService assetService, CatalogService catalogService,
                           AssetQueryService assetQueryService) {
        this.assetService = assetService;
        this.catalogService = catalogService;
        this.assetQueryService = assetQueryService;
    }

    @PostMapping("/assets")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<AssetResponse> create(@Valid @RequestBody AssetCreateRequest request) {
        return ok(assetService.create(request));
    }

    @PutMapping("/assets/{id}")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<AssetResponse> update(@PathVariable long id,
                                             @Valid @RequestBody AssetUpdateRequest request) {
        return ok(assetService.update(id, request));
    }

    @DeleteMapping("/assets/{id}")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Void> disable(@PathVariable long id) {
        assetService.disable(id);
        return ok(null);
    }

    /** 067：持仓列表（契约 §4.6.2）。 */
    @GetMapping("/assets")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Object> listPositions(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String type,
            @RequestParam(required = false, defaultValue = "ALL") String holding,
            @RequestParam(required = false, defaultValue = "ACTIVE") String status,
            @RequestParam(required = false, defaultValue = "marketValue_desc") String sort,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String include) {
        return ok(assetQueryService.list(keyword, type, holding, status, sort, pageNo, pageSize, include));
    }

    /** 068：持仓详情（契约 §4.3.16-A）。 */
    @GetMapping("/assets/{id}")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<Object> positionDetail(@PathVariable long id) {
        return ok(assetQueryService.detail(id));
    }

    @GetMapping("/catalog")
    public ApiResponse<Object> catalog(HttpServletRequest request,
                                       @RequestParam(defaultValue = "DEFAULT") String view,
                                       @RequestParam(required = false) String q,
                                       @RequestParam(required = false) String type,
                                       @RequestParam(required = false) String state,
                                       @RequestParam(required = false) String feedStatus,
                                       @RequestParam(required = false) String sessionStatus,
                                       @RequestParam(defaultValue = "1") int pageNo,
                                       @RequestParam(defaultValue = "50") int pageSize) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        if ("DICTIONARY".equalsIgnoreCase(view)) {
            requireRole(principal, "ADMIN");
            List<String> forbidden = List.of(
                    "q", "type", "state", "feedStatus", "sessionStatus", "pageNo", "pageSize");
            if (forbidden.stream().anyMatch(request.getParameterMap()::containsKey)) {
                throw new BizException(BizCode.PARAM_INVALID, "字典视图不支持标的搜索、分页和持仓筛选参数");
            }
            return ok(catalogService.dictionaryView());
        }
        requireRole(principal, "USER");
        int safePage = Math.max(1, pageNo);
        int safeSize = Math.min(Math.max(1, pageSize), 200);
        CatalogResponse response = catalogService.defaultView(
                principal.userId(), q, type, state, feedStatus, sessionStatus, safePage, safeSize);
        return ok(response);
    }

    @PutMapping("/catalog/order")
    @PreAuthorize("hasRole('USER')")
    public ApiResponse<List<String>> saveOrder(@Valid @RequestBody CatalogOrderRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth.getPrincipal() instanceof AuthenticatedUser principal)) {
            throw new BizException(BizCode.TOKEN_STALE);
        }
        return ok(catalogService.saveOrder(principal.userId(), request));
    }

    private void requireRole(AuthenticatedUser principal, String role) {
        if (!role.equals(principal.role())) {
            throw new BizException(BizCode.FORBIDDEN);
        }
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}

