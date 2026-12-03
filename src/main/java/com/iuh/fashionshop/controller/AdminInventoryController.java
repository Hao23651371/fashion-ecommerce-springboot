package com.iuh.fashionshop.controller;

import com.iuh.fashionshop.dto.AuditForm;
import com.iuh.fashionshop.dto.ReceiptForm;
import com.iuh.fashionshop.service.InventoryService;
import com.iuh.fashionshop.repository.CategoryRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.List;

/**
 * Cung cấp trang quản trị tồn kho, phiếu nhập, kiểm kê và lịch sử biến động.
 * Các thay đổi số lượng được chuyển cho InventoryService để ghi nhận nhất quán.
 */
@Controller
@RequestMapping("/admin/inventory")
public class AdminInventoryController {

    private final InventoryService inventoryService;

    /** Khởi tạo bộ điều khiển kho cùng dịch vụ tồn kho và danh mục. */
    @Autowired
    public AdminInventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    /** Constructor giữ tương thích với các caller/test cũ; truy xuất danh mục vẫn do service đảm nhiệm. */
    @Deprecated
    public AdminInventoryController(InventoryService inventoryService, CategoryRepository ignoredCategoryRepository) {
        this(inventoryService);
    }

    /** Hiển thị danh sách tồn kho hoặc lịch sử theo các bộ lọc đang chọn. */
    @GetMapping
    public String list(@RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "10") int size,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(required = false) Long categoryId,
                       @RequestParam(required = false, defaultValue = "ALL") String stockStatus,
                       @RequestParam(required = false, defaultValue = "stock") String tab,
                       @RequestParam(required = false) String historyKeyword,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate,
                       @RequestParam(required = false, defaultValue = "ALL") String movementType,
                       @RequestParam(required = false, defaultValue = "ALL") String performer,
                       Model model) {

        // 1. Chuẩn hóa phân trang và lấy danh sách tồn kho cùng số liệu tổng quan.
        int validPage = Math.max(0, page);
        int validSize = Math.min(Math.max(1, size), 50);
        Pageable pageable = PageRequest.of(validPage, validSize);

        Page<InventoryService.InventoryItemView> items =
                inventoryService.searchInventory(keyword, categoryId, stockStatus, pageable);

        InventoryService.InventorySummary summary = inventoryService.getInventorySummary();

        // 2. Chỉ truy vấn lịch sử khi người quản trị đang mở tab tương ứng.
        // Lấy lịch sử biến động kho theo bộ lọc nếu xem tab lịch sử
        Page<InventoryService.StockHistoryItemView> historyPage = null;
        if ("history".equalsIgnoreCase(tab)) {
            historyPage = inventoryService.searchHistory(historyKeyword, startDate, endDate, movementType, performer, pageable);
        }

        // 3. Cấp dữ liệu cho hai tab và giữ lại bộ lọc trên giao diện.
        model.addAttribute("pageTitle", "Quản lý Kho Hàng");
        model.addAttribute("items", items);
        model.addAttribute("historyPage", historyPage);
        model.addAttribute("summary", summary);
        model.addAttribute("categories", inventoryService.getAllCategories());
        model.addAttribute("allVariants", inventoryService.getAllVariantsForSelection());
        model.addAttribute("allVariantViews", inventoryService.getAllVariantViewsForSelection());
        model.addAttribute("performers", inventoryService.getDistinctPerformers());
        model.addAttribute("totalHistoryCount", inventoryService.getTotalHistoryCount());
        model.addAttribute("receiptForm", new ReceiptForm());
        model.addAttribute("auditForm", new AuditForm());

        // Params cho tab Tồn kho
        model.addAttribute("keyword", keyword != null ? keyword : "");
        model.addAttribute("selectedCategory", categoryId);
        model.addAttribute("selectedStock", stockStatus);
        model.addAttribute("currentTab", tab);

        // Params cho tab Lịch sử
        model.addAttribute("historyKeyword", historyKeyword != null ? historyKeyword : "");
        model.addAttribute("startDate", startDate != null ? startDate.toString() : "");
        model.addAttribute("endDate", endDate != null ? endDate.toString() : "");
        model.addAttribute("movementType", movementType != null ? movementType : "ALL");
        model.addAttribute("selectedPerformer", performer != null ? performer : "ALL");

        return "admin/inventory";
    }

    /** Nhập kho theo phiếu và phản hồi mã phiếu hoặc lỗi nghiệp vụ cho người quản trị. */
    @PostMapping("/import")
    public String importStock(@ModelAttribute ReceiptForm receiptForm,
                              RedirectAttributes redirectAttributes) {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            String userEmail = (auth != null) ? auth.getName() : null;

            ReceiptForm receipt = inventoryService.importStockReceipt(receiptForm, userEmail);
            redirectAttributes.addFlashAttribute("successMessage",
                    "Đã tạo phiếu nhập " + receipt.getReceiptCode() + " thành công cho "
                            + receipt.getTotalQuantity() + " sản phẩm (" + receipt.toReceiptItems().size() + " mã SKU).");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Lỗi khi nhập kho: " + e.getMessage());
        }
        return "redirect:/admin/inventory";
    }

    /** Lưu kết quả kiểm kê, bao gồm chênh lệch ròng và số mã SKU đã đối chiếu. */
    @PostMapping("/audit")
    public String auditStock(@ModelAttribute AuditForm auditForm,
                             RedirectAttributes redirectAttributes) {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            String userEmail = (auth != null) ? auth.getName() : null;

            AuditForm result = inventoryService.auditStockReceipt(auditForm, userEmail);
            int skuCount = result.toAuditItems().size();
            String diffText = result.getTotalDiff() > 0
                    ? "+" + result.getTotalDiff()
                    : String.valueOf(result.getTotalDiff());
            redirectAttributes.addFlashAttribute("successMessage",
                    "Đã lưu phiếu kiểm kê " + result.getAuditCode() + " thành công cho "
                            + skuCount + " mã SKU (Chênh lệch ròng: " + diffText + " chiếc).");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Lỗi khi kiểm kê kho: " + e.getMessage());
        }
        return "redirect:/admin/inventory";
    }

    /** Trả lịch sử biến động của một biến thể cho giao diện tra cứu nhanh. */
    @GetMapping("/api/history/{variantId}")
    @ResponseBody
    public ResponseEntity<List<InventoryService.StockHistoryItemView>> getVariantHistory(@PathVariable Long variantId) {
        List<InventoryService.StockHistoryItemView> history = inventoryService.getVariantHistory(variantId);
        return ResponseEntity.ok(history);
    }
}
