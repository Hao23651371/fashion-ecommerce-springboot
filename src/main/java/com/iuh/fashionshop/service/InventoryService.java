package com.iuh.fashionshop.service;

import com.iuh.fashionshop.dto.AuditForm;
import com.iuh.fashionshop.dto.ReceiptForm;
import com.iuh.fashionshop.model.*;
import com.iuh.fashionshop.model.enums.StockMovementType;
import com.iuh.fashionshop.model.enums.VariantStatus;
import com.iuh.fashionshop.repository.CategoryRepository;
import com.iuh.fashionshop.repository.ProductVariantRepository;
import com.iuh.fashionshop.repository.StockHistoryRepository;
import com.iuh.fashionshop.repository.UserProfileRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Điều phối nghiệp vụ tồn kho, phiếu nhập, kiểm kê và lịch sử biến động.
 * Mọi thay đổi số lượng đều được ghi nhận để truy vết theo từng biến thể.
 */
@Service
public class InventoryService {

    private static final Map<String, String> COLOR_HEX = Map.ofEntries(
            Map.entry("be", "#d8c3a5"),
            Map.entry("trắng", "#ffffff"),
            Map.entry("xanh nhạt", "#bcd4e6"),
            Map.entry("đen", "#111111"),
            Map.entry("camel", "#c19a6b"),
            Map.entry("xám tro", "#8d9096"),
            Map.entry("kem", "#f3ead3"),
            Map.entry("xanh denim", "#4a6fa5"),
            Map.entry("nâu", "#6f4e37"),
            Map.entry("xanh rêu", "#6b7a3d"),
            Map.entry("hồng phấn", "#f4c2c2"),
            Map.entry("xanh navy", "#1f2a44")
    );
    private static final String DEFAULT_HEX = "#cfcfcf";
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final ProductVariantRepository variantRepository;
    private final StockHistoryRepository stockHistoryRepository;
    private final UserProfileRepository userProfileRepository;
    private final CategoryRepository categoryRepository;

    /**
     * Khởi tạo dịch vụ kho cùng các kho dữ liệu liên quan.
     */
    public InventoryService(ProductVariantRepository variantRepository,
                            StockHistoryRepository stockHistoryRepository,
                            UserProfileRepository userProfileRepository,
                            CategoryRepository categoryRepository) {
        this.variantRepository = variantRepository;
        this.stockHistoryRepository = stockHistoryRepository;
        this.userProfileRepository = userProfileRepository;
        this.categoryRepository = categoryRepository;
    }

    /**
     * Tra mã màu hiển thị trong kho; màu chưa khai báo dùng màu mặc định.
     */
    public static String getHexColor(String colorName) {
        if (colorName == null || colorName.isBlank()) return DEFAULT_HEX;
        return COLOR_HEX.getOrDefault(colorName.trim().toLowerCase(Locale.ROOT), DEFAULT_HEX);
    }

    /**
     * Định dạng giá trị tiền theo quy ước hiển thị tiếng Việt.
     */
    public static String formatCurrency(BigDecimal amount) {
        if (amount == null) return "0 đ";
        return NumberFormat.getNumberInstance(new Locale("vi", "VN")).format(amount) + " đ";
    }

    @Transactional(readOnly = true)
    public List<Category> getAllCategories() {
        return categoryRepository.findAll();
    }

    /**
     * Tìm biến thể theo từ khóa, danh mục và ngưỡng tồn kho để phân trang kết quả.
     */
    @Transactional(readOnly = true)
    public Page<InventoryItemView> searchInventory(String keyword, Long categoryId, String stockStatus, Pageable pageable) {
        // 1. Nạp biến thể cùng sản phẩm và danh mục để tránh tra cứu thiếu dữ liệu.
        List<ProductVariant> all = variantRepository.findAllWithProductAndCategory();

        // 2. Áp dụng đồng thời bộ lọc từ khóa, danh mục và mức tồn kho.
        List<InventoryItemView> filtered = all.stream()
                .filter(v -> {
                    if (keyword == null || keyword.isBlank()) return true;
                    String kw = keyword.trim().toLowerCase(Locale.ROOT);
                    String prodName = v.getProduct() != null ? v.getProduct().getName().toLowerCase(Locale.ROOT) : "";
                    String sku = v.getSku() != null ? v.getSku().toLowerCase(Locale.ROOT) : "";
                    String catName = (v.getProduct() != null && v.getProduct().getCategory() != null)
                            ? v.getProduct().getCategory().getName().toLowerCase(Locale.ROOT) : "";
                    return prodName.contains(kw) || sku.contains(kw) || catName.contains(kw);
                })
                .filter(v -> {
                    if (categoryId == null) return true;
                    return v.getProduct() != null
                            && v.getProduct().getCategory() != null
                            && categoryId.equals(v.getProduct().getCategory().getId());
                })
                .filter(v -> {
                    if (stockStatus == null || stockStatus.isBlank() || "ALL".equalsIgnoreCase(stockStatus))
                        return true;
                    int stock = v.getStockQuantity();
                    return switch (stockStatus.toUpperCase(Locale.ROOT)) {
                        case "OUT" -> stock == 0;
                        case "LOW" -> stock > 0 && stock < 5;
                        case "AVAILABLE" -> stock >= 5;
                        default -> true;
                    };
                })
                .map(this::toItemView)
                .toList();

        // 3. Cắt trang sau khi lọc để tổng số trang phản ánh đúng kết quả.
        int start = (int) pageable.getOffset();
        int end = Math.min(start + pageable.getPageSize(), filtered.size());
        List<InventoryItemView> pageContent = (start <= end && start < filtered.size())
                ? filtered.subList(start, end)
                : Collections.emptyList();

        return new PageImpl<>(pageContent, pageable, filtered.size());
    }

    /**
     * Tổng hợp số mã hàng, lượng tồn và giá trị tồn kho hiện tại.
     */
    @Transactional(readOnly = true)
    public InventorySummary getInventorySummary() {
        List<ProductVariant> all = variantRepository.findAllWithProductAndCategory();

        long totalSkus = all.size();
        long totalStock = all.stream().mapToLong(ProductVariant::getStockQuantity).sum();
        long lowStockCount = all.stream().filter(v -> v.getStockQuantity() > 0 && v.getStockQuantity() < 5).count();

        long outOfStockCount = all.stream().filter(v -> v.getStockQuantity() == 0).count();
        long totalValue = all.stream()
                .mapToLong(v -> {
                    BigDecimal price = v.getProduct() != null ? v.getProduct().getCurrentPrice() : BigDecimal.ZERO;
                    return price.multiply(BigDecimal.valueOf(v.getStockQuantity())).longValue();
                })
                .sum();

        return new InventorySummary(
                totalSkus,
                totalStock,
                lowStockCount,
                outOfStockCount,
                formatCurrency(BigDecimal.valueOf(totalValue))
        );
    }

    /**
     * Lấy các biến thể kèm sản phẩm để chọn khi lập phiếu kho.
     */
    @Transactional(readOnly = true)
    public List<ProductVariant> getAllVariantsForSelection() {
        return variantRepository.findAllWithProductAndCategory();
    }

    /**
     * Chuyển các biến thể thành dữ liệu hiển thị trong danh sách chọn của phiếu.
     */
    @Transactional(readOnly = true)
    public List<InventoryItemView> getAllVariantViewsForSelection() {
        return variantRepository.findAllWithProductAndCategory().stream()
                .map(this::toItemView)
                .toList();
    }

    /**
     * Sinh mã phiếu nhập theo ngày và thứ tự lịch sử hiện có.
     */
    private synchronized String generateReceiptCode() {
        String datePrefix = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        long nextNum = stockHistoryRepository.count() + 1;
        return String.format("PN-%s-%04d", datePrefix, nextNum);
    }

    /**
     * Sinh mã phiếu kiểm kê theo quy ước PKK và thứ tự lịch sử hiện có.
     */
    private synchronized String generateAuditCode() {
        String datePrefix = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        long nextNum = stockHistoryRepository.count() + 1;
        return String.format("PKK-%s-%04d", datePrefix, nextNum);
    }

    /**
     * Nhập nhiều biến thể trong cùng phiếu và lưu lịch sử cho từng lần tăng tồn.
     *
     * @throws IllegalArgumentException nếu phiếu rỗng, biến thể không hợp lệ,
     *                                  số lượng không dương hoặc giá nhập âm
     */
    @Transactional
    public ReceiptForm importStockReceipt(ReceiptForm form, String performedByEmail) {
        // 1. Chuẩn hóa dòng phiếu và chặn dữ liệu nhập không hợp lệ.
        if (form == null) {
            throw new IllegalArgumentException("Dữ liệu phiếu nhập không hợp lệ");
        }
        List<ReceiptForm.ReceiptItem> items = form.toReceiptItems();
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Vui lòng chọn ít nhất một biến thể để nhập kho.");
        }

        for (int i = 0; i < items.size(); i++) {
            ReceiptForm.ReceiptItem item = items.get(i);
            if (item.getVariantId() == null) {
                throw new IllegalArgumentException("Dòng " + (i + 1) + ": Vui lòng chọn mã SKU / biến thể sản phẩm.");
            }
            if (item.getQuantity() == null || item.getQuantity() <= 0) {
                throw new IllegalArgumentException("Dòng " + (i + 1) + ": Số lượng nhập kho phải lớn hơn 0.");
            }
            if (item.getImportPrice() != null && item.getImportPrice().signum() < 0) {
                throw new IllegalArgumentException("Dòng " + (i + 1) + ": Đơn giá nhập không được âm.");
            }
        }

        // 2. Gắn người thao tác và thông tin chung cho phiếu nhập.
        UserProfile performedBy = null;
        if (performedByEmail != null && !performedByEmail.isBlank()) {
            performedBy = userProfileRepository.findByAccountEmail(performedByEmail).orElse(null);
        }

        String receiptCode = generateReceiptCode();
        String finalSupplier = (form.getSupplier() != null && !form.getSupplier().isBlank())
                ? form.getSupplier().trim() : null;
        String finalReason = (form.getReason() != null && !form.getReason().isBlank())
                ? form.getReason().trim() : "Nhập hàng vào kho";

        // 3. Tăng tồn từng biến thể và ghi lại số lượng sau nhập.
        for (ReceiptForm.ReceiptItem item : items) {
            ProductVariant variant = variantRepository.findById(item.getVariantId())
                    .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy biến thể sản phẩm có ID: " + item.getVariantId()));

            variant.increaseStock(item.getQuantity());
            variantRepository.save(variant);

            StockHistory history = new StockHistory();
            history.setVariant(variant);
            history.setType(StockMovementType.IMPORT);
            history.setQuantityChange(item.getQuantity());
            history.setStockAfter(variant.getStockQuantity());
            history.setSupplier(finalSupplier);
            history.setImportPrice(item.getImportPrice());
            history.setReason(finalReason);
            history.setReceiptCode(receiptCode);
            history.setPerformedBy(performedBy);
            history.setCreatedAt(LocalDateTime.now());
            stockHistoryRepository.save(history);
        }

        form.setReceiptCode(receiptCode);
        form.setSupplier(finalSupplier);
        form.setReason(finalReason);
        form.setCreatedAt(LocalDateTime.now());
        if (performedBy != null) {
            form.setPerformedBy(performedBy.getFullName() != null ? performedBy.getFullName() : performedByEmail);
        } else {
            form.setPerformedBy(performedByEmail);
        }
        return form;
    }

    /**
     * Chuyển danh sách dòng nhập thành phiếu chuẩn trước khi áp dụng nghiệp vụ nhập kho.
     */
    @Transactional
    public ReceiptForm importMultiStock(List<ImportItem> items, String supplier, String reason, String performedByEmail) {
        ReceiptForm form = new ReceiptForm();
        form.setSupplier(supplier);
        form.setReason(reason);
        if (items != null) {
            for (ImportItem item : items) {
                form.getVariantId().add(item.variantId());
                form.getQuantity().add(item.quantity());
                form.getImportPrice().add(item.importPrice());
            }
        }
        return importStockReceipt(form, performedByEmail);
    }

    /**
     * Nhập một biến thể và ghi lịch sử kho thông qua quy trình phiếu dùng chung.
     *
     * @throws IllegalArgumentException nếu số lượng nhập không lớn hơn 0
     */
    @Transactional
    public void importStock(Long variantId, int quantity, String supplier, BigDecimal importPrice, String reason, String performedByEmail) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Số lượng nhập kho phải lớn hơn 0");
        }
        importMultiStock(List.of(new ImportItem(variantId, quantity, importPrice)), supplier, reason, performedByEmail);
    }

    /**
     * Ghi 1 dòng lịch sử kho cho biến động do ĐƠN HÀNG gây ra
     * (SALE khi đặt hàng, CANCELLED_ORDER khi hủy đơn).
     * <p>
     * Gọi SAU KHI đã cộng/trừ tồn kho trên variant (để stockAfter đúng) và SAU KHI đơn đã được lưu
     * (để có order_id). performedBy = null nghĩa là "Hệ thống tự động" trên trang Kho.
     *
     * @param quantityChange số dương = tăng kho, số âm = giảm kho
     */
    @Transactional
    public void recordOrderMovement(ProductVariant variant,
                                    StockMovementType type,
                                    int quantityChange,
                                    Order order,
                                    String reason) {
        StockHistory history = new StockHistory();
        history.setVariant(variant);
        history.setType(type);
        history.setQuantityChange(quantityChange);
        history.setStockAfter(variant.getStockQuantity());
        history.setOrder(order);
        history.setPerformedBy(null);
        if (reason != null && reason.length() > 255) {
            reason = reason.substring(0, 255);
        }
        history.setReason(reason);
        history.setCreatedAt(LocalDateTime.now());
        stockHistoryRepository.save(history);
    }

    /**
     * Đối chiếu tồn thực tế cho nhiều biến thể và ghi lịch sử chung mã phiếu PKK.
     *
     * @throws IllegalArgumentException nếu dòng bị trùng, thiếu biến thể hoặc tồn thực tế âm
     */
    @Transactional
    public AuditForm auditStockReceipt(AuditForm form, String performedByEmail) {
        // 1. Kiểm tra phiếu, bảo đảm mỗi biến thể chỉ xuất hiện một lần.
        if (form == null) {
            throw new IllegalArgumentException("Dữ liệu phiếu kiểm kê không hợp lệ.");
        }
        List<AuditForm.AuditItem> items = form.toAuditItems();
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Vui lòng chọn ít nhất một biến thể để kiểm kê.");
        }

        Set<Long> seenVariantIds = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            AuditForm.AuditItem item = items.get(i);
            if (item.getVariantId() == null) {
                throw new IllegalArgumentException("Dòng " + (i + 1) + ": Vui lòng chọn mã SKU / biến thể sản phẩm.");
            }
            if (!seenVariantIds.add(item.getVariantId())) {
                throw new IllegalArgumentException("Dòng " + (i + 1) + ": Biến thể bị trùng lặp trong cùng phiếu kiểm kê.");
            }
            if (item.getActualStock() == null || item.getActualStock() < 0) {
                throw new IllegalArgumentException("Dòng " + (i + 1) + ": Số lượng tồn thực tế phải là số nguyên không âm (>= 0).");
            }
        }

        // 2. Xác định người kiểm kê và thông tin chung của phiếu.
        UserProfile performedBy = null;
        if (performedByEmail != null && !performedByEmail.isBlank()) {
            performedBy = userProfileRepository.findByAccountEmail(performedByEmail).orElse(null);
        }

        String auditCode = generateAuditCode();
        String commonReason = (form.getReason() != null && !form.getReason().isBlank())
                ? form.getReason().trim() : "Kiểm kê định kỳ";

        int totalDiff = 0;
        int changedCount = 0;

        // 3. Điều chỉnh tồn theo số đếm thực tế và ghi chênh lệch vào lịch sử.
        for (AuditForm.AuditItem item : items) {
            ProductVariant variant = variantRepository.findById(item.getVariantId())
                    .orElseThrow(() -> new IllegalArgumentException("Không tìm thấy biến thể sản phẩm có ID: " + item.getVariantId()));

            int currentStock = variant.getStockQuantity();
            int actualStock = item.getActualStock();
            int diff = actualStock - currentStock;
            totalDiff += diff;
            if (diff != 0) {
                changedCount++;
            }

            variant.setStockQuantity(actualStock);
            variantRepository.save(variant);

            String rowReason = (item.getReason() != null && !item.getReason().isBlank())
                    ? item.getReason().trim()
                    : commonReason;
            if (rowReason.length() > 255) {
                rowReason = rowReason.substring(0, 255);
            }

            StockHistory history = new StockHistory();
            history.setVariant(variant);
            history.setType(StockMovementType.ADJUSTMENT);
            history.setQuantityChange(diff);
            history.setStockAfter(actualStock);
            history.setReason(rowReason);
            history.setReceiptCode(auditCode);
            history.setPerformedBy(performedBy);
            history.setCreatedAt(LocalDateTime.now());
            stockHistoryRepository.save(history);
        }

        form.setAuditCode(auditCode);
        form.setReason(commonReason);
        form.setTotalDiff(totalDiff);
        form.setChangedItemCount(changedCount);
        form.setCreatedAt(LocalDateTime.now());
        if (performedBy != null) {
            form.setPerformedBy(performedBy.getFullName() != null ? performedBy.getFullName() : performedByEmail);
        } else {
            form.setPerformedBy(performedByEmail);
        }
        return form;
    }

    /**
     * Kiểm kê một biến thể và ghi nhận chênh lệch qua quy trình phiếu chung.
     *
     * @throws IllegalArgumentException nếu số lượng tồn thực tế âm
     */
    @Transactional
    public void auditStock(Long variantId, int actualStock, String reason, String performedByEmail) {
        if (actualStock < 0) {
            throw new IllegalArgumentException("Số lượng tồn thực tế không được âm");
        }
        AuditForm form = new AuditForm();
        form.setReason(reason);
        form.getVariantId().add(variantId);
        form.getActualStock().add(actualStock);
        auditStockReceipt(form, performedByEmail);
    }

    /**
     * Lấy lịch sử biến động mới nhất trước cho một biến thể.
     */
    @Transactional(readOnly = true)
    public List<StockHistoryItemView> getVariantHistory(Long variantId) {
        return stockHistoryRepository.findByVariantIdOrderByCreatedAtDesc(variantId).stream()
                .map(this::toHistoryView)
                .toList();
    }

    /**
     * Lọc lịch sử kho theo từ khóa, thời gian, loại biến động và người thực hiện.
     */
    @Transactional(readOnly = true)
    public Page<StockHistoryItemView> searchHistory(String keyword,
                                                    LocalDate startDate,
                                                    LocalDate endDate,
                                                    String movementType,
                                                    String performer,
                                                    Pageable pageable) {
        // 1. Nạp dữ liệu liên quan để áp dụng đầy đủ các bộ lọc lịch sử.
        List<StockHistory> all = stockHistoryRepository.findAllWithDetails();

        // 2. Lọc theo nội dung, ngày, loại biến động và người thao tác.
        List<StockHistoryItemView> filtered = all.stream()
                .filter(h -> {
                    if (keyword == null || keyword.isBlank()) return true;
                    String kw = keyword.trim().toLowerCase(Locale.ROOT);
                    String receiptCode = h.getReceiptCode() != null ? h.getReceiptCode().toLowerCase(Locale.ROOT) : "";
                    String prodName = (h.getVariant() != null && h.getVariant().getProduct() != null)
                            ? h.getVariant().getProduct().getName().toLowerCase(Locale.ROOT) : "";
                    String sku = (h.getVariant() != null && h.getVariant().getSku() != null)
                            ? h.getVariant().getSku().toLowerCase(Locale.ROOT) : "";
                    String size = (h.getVariant() != null && h.getVariant().getSize() != null)
                            ? h.getVariant().getSize().toLowerCase(Locale.ROOT) : "";
                    String color = (h.getVariant() != null && h.getVariant().getColor() != null)
                            ? h.getVariant().getColor().toLowerCase(Locale.ROOT) : "";
                    String reason = h.getReason() != null ? h.getReason().toLowerCase(Locale.ROOT) : "";
                    String supplier = h.getSupplier() != null ? h.getSupplier().toLowerCase(Locale.ROOT) : "";

                    return receiptCode.contains(kw)
                            || prodName.contains(kw)
                            || sku.contains(kw)
                            || size.contains(kw)
                            || color.contains(kw)
                            || reason.contains(kw)
                            || supplier.contains(kw);
                })
                .filter(h -> {
                    if (startDate == null) return true;
                    if (h.getCreatedAt() == null) return false;
                    return !h.getCreatedAt().isBefore(startDate.atStartOfDay());
                })
                .filter(h -> {
                    if (endDate == null) return true;
                    if (h.getCreatedAt() == null) return false;
                    return !h.getCreatedAt().isAfter(endDate.atTime(23, 59, 59, 999999999));
                })
                .filter(h -> {
                    if (movementType == null || movementType.isBlank() || "ALL".equalsIgnoreCase(movementType))
                        return true;
                    return h.getType() != null && h.getType().name().equalsIgnoreCase(movementType.trim());
                })
                .filter(h -> {
                    if (performer == null || performer.isBlank() || "ALL".equalsIgnoreCase(performer)) return true;
                    if ("SYSTEM".equalsIgnoreCase(performer.trim())) {
                        return h.getPerformedBy() == null;
                    }
                    if (h.getPerformedBy() == null) return false;
                    try {
                        Long pid = Long.parseLong(performer.trim());
                        return pid.equals(h.getPerformedBy().getId());
                    } catch (NumberFormatException e) {
                        String pkw = performer.trim().toLowerCase(Locale.ROOT);
                        String name = h.getPerformedBy().getFullName() != null
                                ? h.getPerformedBy().getFullName().toLowerCase(Locale.ROOT) : "";
                        String email = (h.getPerformedBy().getAccount() != null && h.getPerformedBy().getAccount().getEmail() != null)
                                ? h.getPerformedBy().getAccount().getEmail().toLowerCase(Locale.ROOT) : "";
                        return name.contains(pkw) || email.contains(pkw);
                    }
                })
                .map(this::toHistoryView)
                .toList();

        // 3. Phân trang sau lọc để giữ chính xác tổng số bản ghi.
        int start = (int) pageable.getOffset();
        int end = Math.min(start + pageable.getPageSize(), filtered.size());
        List<StockHistoryItemView> pageContent = (start <= end && start < filtered.size())
                ? filtered.subList(start, end)
                : Collections.emptyList();

        return new PageImpl<>(pageContent, pageable, filtered.size());
    }

    /**
     * Lấy nhân viên duy nhất đã ghi nhận thao tác kho để phục vụ bộ lọc.
     */
    @Transactional(readOnly = true)
    public List<UserProfile> getDistinctPerformers() {
        return stockHistoryRepository.findDistinctPerformers();
    }

    /**
     * Đếm toàn bộ bản ghi lịch sử để hiển thị tổng quan kho.
     */
    @Transactional(readOnly = true)
    public long getTotalHistoryCount() {
        return stockHistoryRepository.count();
    }

    /**
     * Chuyển biến thể thành dòng tồn kho với nhãn trạng thái theo ngưỡng còn hàng.
     */
    private InventoryItemView toItemView(ProductVariant v) {
        // 1. Chọn ảnh sản phẩm ưu tiên trước khi dựng thông tin biến thể.
        Product p = v.getProduct();
        String img = "";
        if (p != null) {
            if (p.getImageUrl() != null && !p.getImageUrl().isBlank()) {
                img = p.getImageUrl();
            } else if (p.getImages() != null && !p.getImages().isEmpty()) {
                img = p.getImages().get(0).getImageUrl();
            }
        }

        // 2. Gán nhãn cảnh báo theo ngưỡng tồn kho dùng trong giao diện.
        int stock = v.getStockQuantity();
        String statusText;
        String statusClass;
        if (stock == 0) {
            statusText = "Hết hàng";
            statusClass = "stock-out";
        } else if (stock < 5) {
            statusText = "Sắp hết (" + stock + ")";
            statusClass = "stock-low";
        } else {
            statusText = "Còn hàng";
            statusClass = "stock-ok";
        }

        // 3. Tập hợp dữ liệu sản phẩm, biến thể và trạng thái để hiển thị.
        return new InventoryItemView(
                v.getId(),
                v.getSku() != null ? v.getSku() : String.format("#VAR-%04d", v.getId()),
                p != null ? p.getId() : null,
                p != null ? p.getName() : "Không tên",
                (p != null && p.getCategory() != null) ? p.getCategory().getName() : "Chưa phân loại",
                img,
                v.getSize(),
                v.getColor(),
                getHexColor(v.getColor()),
                p != null ? formatCurrency(p.getCurrentPrice()) : "0 đ",
                stock,
                statusText,
                statusClass,
                v.getStatus() == VariantStatus.ACTIVE ? "Đang bán" : "Tạm dừng"
        );
    }

    /**
     * Chuyển bản ghi lịch sử thành dữ liệu hiển thị và nhận diện thao tác tự động.
     */
    private StockHistoryItemView toHistoryView(StockHistory h) {
        // 1. Chuẩn hóa loại biến động thành nhãn và kiểu huy hiệu giao diện.
        String typeLabel = switch (h.getType()) {
            case IMPORT -> "Nhập kho";
            case ADJUSTMENT -> "Kiểm kê / Điều chỉnh";
            case SALE -> "Bán hàng";
            case CANCELLED_ORDER -> "Hủy đơn hoàn kho";
        };
        String typeClass = switch (h.getType()) {
            case IMPORT -> "badge-import";
            case ADJUSTMENT -> "badge-adjust";
            case SALE -> "badge-sale";
            case CANCELLED_ORDER -> "badge-cancel";
        };

        // 2. Hiển thị người thực hiện và mã phiếu theo dữ liệu sẵn có.
        String performer = "Hệ thống tự động";
        if (h.getPerformedBy() != null) {
            if (h.getPerformedBy().getFullName() != null && !h.getPerformedBy().getFullName().isBlank()) {
                performer = h.getPerformedBy().getFullName();
            } else if (h.getPerformedBy().getAccount() != null && h.getPerformedBy().getAccount().getEmail() != null) {
                performer = h.getPerformedBy().getAccount().getEmail();
            }
        }

        String formattedChange = (h.getQuantityChange() > 0 ? "+" : "") + h.getQuantityChange();
        String receiptCode = (h.getReceiptCode() != null && !h.getReceiptCode().isBlank())
                ? h.getReceiptCode()
                : ("#LOG-" + h.getId());

        // 3. Tổng hợp thông tin biến thể, chênh lệch và thời điểm ghi nhận.
        return new StockHistoryItemView(
                h.getId(),
                receiptCode,
                h.getVariant() != null ? h.getVariant().getId() : null,
                h.getVariant() != null ? h.getVariant().getSku() : "",
                (h.getVariant() != null && h.getVariant().getProduct() != null) ? h.getVariant().getProduct().getName() : "",
                (h.getVariant() != null) ? (h.getVariant().getSize() + " / " + h.getVariant().getColor()) : "",
                typeLabel,
                typeClass,
                formattedChange,
                h.getQuantityChange(),
                h.getStockAfter(),
                h.getSupplier() != null ? h.getSupplier() : "-",
                h.getImportPrice() != null ? formatCurrency(h.getImportPrice()) : "-",
                h.getReason() != null ? h.getReason() : "",
                performer,
                h.getCreatedAt() != null ? h.getCreatedAt().format(DATE_TIME_FORMATTER) : ""
        );
    }

    public record ImportItem(
            Long variantId,
            int quantity,
            BigDecimal importPrice
    ) {
    }

    public record InventorySummary(
            long totalSkus,
            long totalStock,
            long lowStockCount,
            long outOfStockCount,
            String totalInventoryValue
    ) {
    }

    public record InventoryItemView(
            Long id,
            String sku,
            Long productId,
            String productName,
            String categoryName,
            String imageUrl,
            String size,
            String color,
            String colorHex,
            String price,
            int stockQuantity,
            String stockStatusText,
            String stockStatusClass,
            String status
    ) {
    }

    public record StockHistoryItemView(
            Long id,
            String receiptCode,
            Long variantId,
            String sku,
            String productName,
            String variantDetails,
            String typeLabel,
            String typeClass,
            String formattedChange,
            int quantityChange,
            int stockAfter,
            String supplier,
            String importPrice,
            String reason,
            String performer,
            String createdAt
    ) {
    }
}
