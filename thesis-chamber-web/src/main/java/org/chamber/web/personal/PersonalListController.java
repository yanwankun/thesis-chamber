package org.chamber.web.personal;

import org.chamber.app.personal.dto.FavoriteDetailResponse;
import org.chamber.app.personal.dto.FavoriteGroupRequest;
import org.chamber.app.personal.dto.FavoriteItemsRequest;
import org.chamber.app.personal.dto.FavoriteListResponse;
import org.chamber.app.personal.dto.WatchItemsRequest;
import org.chamber.app.personal.dto.WatchItemsResponse;
import org.chamber.web.web.ApiResponse;
import org.chamber.web.web.TraceIdFilter;
import org.slf4j.MDC;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.chamber.app.personal.FavoriteService;
import org.chamber.app.personal.WatchItemService;

/** 104～108 收藏与常看个性化入口。 */
@RestController
@PreAuthorize("hasRole('USER')")
public class PersonalListController {
    private final FavoriteService favoriteService;
    private final WatchItemService watchItemService;

    public PersonalListController(FavoriteService favoriteService, WatchItemService watchItemService) {
        this.favoriteService = favoriteService;
        this.watchItemService = watchItemService;
    }

    @GetMapping("/favorites")
    public ApiResponse<FavoriteListResponse> list() {
        return ok(favoriteService.list());
    }

    @PostMapping("/favorites")
    public ApiResponse<FavoriteListResponse.Group> create(@RequestBody FavoriteGroupRequest request) {
        return ok(favoriteService.create(request));
    }

    @GetMapping("/favorites/{id}")
    public ApiResponse<FavoriteDetailResponse> detail(
            @PathVariable long id,
            @RequestParam(defaultValue = "1") int pageNo,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ok(favoriteService.detail(id, Math.max(1, pageNo), Math.min(Math.max(1, pageSize), 100)));
    }

    @PutMapping("/favorites/{id}")
    public ApiResponse<FavoriteListResponse.Group> update(
            @PathVariable long id,
            @RequestBody FavoriteGroupRequest request) {
        return ok(favoriteService.update(id, request));
    }

    @DeleteMapping("/favorites/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        favoriteService.delete(id);
        return ok(null);
    }

    @PostMapping("/favorites/{id}/items")
    public ApiResponse<FavoriteItemsRequest.AddResult> addItems(
            @PathVariable long id,
            @RequestBody FavoriteItemsRequest request) {
        return ok(favoriteService.addItems(id, request));
    }

    @DeleteMapping("/favorites/{id}/items/{itemId}")
    public ApiResponse<Void> removeItem(@PathVariable long id, @PathVariable long itemId) {
        favoriteService.removeItem(id, itemId);
        return ok(null);
    }

    @GetMapping("/watch-items")
    public ApiResponse<WatchItemsResponse> watchList() {
        return ok(watchItemService.list());
    }

    @PutMapping("/watch-items")
    public ApiResponse<WatchItemsResponse> replaceWatch(@RequestBody WatchItemsRequest request) {
        return ok(watchItemService.replace(request));
    }

    private static <T> ApiResponse<T> ok(T data) {
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        return ApiResponse.ok(data, traceId != null ? traceId : "");
    }
}
