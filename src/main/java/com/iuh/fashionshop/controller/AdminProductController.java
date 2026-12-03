package com.iuh.fashionshop.controller;

import com.iuh.fashionshop.model.Category;
import com.iuh.fashionshop.model.Product;
import com.iuh.fashionshop.model.ProductImage;
import com.iuh.fashionshop.model.ProductVariant;
import com.iuh.fashionshop.model.enums.CategoryStatus;
import com.iuh.fashionshop.model.enums.Gender;
import com.iuh.fashionshop.model.enums.ProductStatus;
import com.iuh.fashionshop.model.enums.VariantStatus;
import com.iuh.fashionshop.service.AdminProductService;
import com.iuh.fashionshop.service.CloudinaryService;
import com.iuh.fashionshop.service.ProductSearchService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.*;

/**
 * Tiếp nhận nghiệp vụ quản trị sản phẩm, biến thể và trạng thái kinh doanh.
 * Sản phẩm chỉ được công khai khi danh mục liên kết đang hiển thị.
 */
@Controller
@RequestMapping("/admin/products")
public class AdminProductController {

    private static final List<String> STANDARD_SIZES = List.of("XS", "S", "M", "L", "XL", "2XL", "3XL", "FREESIZE");
    private static final List<String> STANDARD_COLORS = List.of("Đen", "Trắng", "Be", "Xám", "Xanh navy", "Xanh nhạt", "Kem", "Camel", "Xanh denim", "Nâu");

    private final AdminProductService productService;

    private final ProductSearchService searchService;
    private final CloudinaryService cloudinaryService;

    /**
     * Khởi tạo bộ điều khiển cùng kho dữ liệu và dịch vụ ảnh, tìm kiếm.
     */
    public AdminProductController(AdminProductService productService,
                                  ProductSearchService searchService,
                                  CloudinaryService cloudinaryService) {
        this.productService = productService;
        this.searchService = searchService;
        this.cloudinaryService = cloudinaryService;
    }

    /**
     * Lọc sản phẩm theo ngưỡng tồn để thống nhất trạng thái kho trên danh sách.
     */
    private static boolean matchesStock(Product product, String stock) {
        if (stock == null || stock.isBlank()) return true;
        int quantity = new ProductRow(product).getStock();
        return "LOW".equals(stock) ? quantity > 0 && quantity < 5
                : "OUT".equals(stock) ? quantity == 0 : "AVAILABLE".equals(stock) && quantity >= 5;
    }

    /**
     * Định dạng số tiền theo quy ước hiển thị tiếng Việt.
     */
    private static String format(java.math.BigDecimal value) {
        return NumberFormat.getNumberInstance(new Locale("vi", "VN")).format(value);
    }

    /**
     * Hiển thị danh sách sản phẩm theo bộ lọc và số liệu tồn kho tổng quan.
     */
    ///admin/products
    @GetMapping
    public String list(@RequestParam(defaultValue = "0") int page,
                       @RequestParam(defaultValue = "10") int size,
                       @RequestParam(required = false) String keyword,
                       @RequestParam(required = false) Long categoryId,
                       @RequestParam(required = false) ProductStatus status,
                       @RequestParam(required = false) String stock,
                       Model model) {
        // 1. Lọc sản phẩm theo từ khóa, danh mục, trạng thái và ngưỡng tồn.
        int safeSize = Math.min(Math.max(size, 1), 50);
        List<Product> filtered = productService.findAll().stream()
                .filter(product -> keyword == null || keyword.isBlank()
                        || product.getName().toLowerCase(Locale.ROOT).contains(keyword.trim().toLowerCase(Locale.ROOT))
                        || product.getId().toString().equals(keyword.trim())
                        || product.getCategory().getName().toLowerCase(Locale.ROOT)
                        .contains(keyword.trim().toLowerCase(Locale.ROOT)))
                .filter(product -> categoryId == null || product.getCategory().getId().equals(categoryId))
                .filter(product -> status == null || product.getStatus() == status)
                .filter(product -> matchesStock(product, stock))
                .toList();

        // 2. Phân trang kết quả và tính giá trị tồn để hiển thị tổng quan.
        int safePage = Math.max(0, page);
        int from = Math.min(safePage * safeSize, filtered.size());
        int to = Math.min(from + safeSize, filtered.size());
        Page<Product> productPage = new PageImpl<>(filtered.subList(from, to),
                PageRequest.of(safePage, safeSize), filtered.size());
        long inventoryValue = productService.findAll().stream()
                .mapToLong(product -> new ProductRow(product).getInventoryValue())
                .sum();

        // 3. Gửi dữ liệu danh sách, bộ lọc và thống kê sang giao diện quản trị.
        model.addAttribute("pageTitle", "Sản phẩm");
        model.addAttribute("products", productPage.map(ProductRow::new));
        model.addAttribute("categories", productService.allCategories());
        model.addAttribute("categoryCount", productService.countCategories());
        model.addAttribute("productCount", productService.countProducts());
        model.addAttribute("inventoryValue", format(new java.math.BigDecimal(inventoryValue)) + " đ");
        model.addAttribute("keyword", keyword);
        model.addAttribute("selectedCategory", categoryId);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("selectedStock", stock);
        model.addAttribute("lowStockCount", productService.findAll().stream()
                .filter(p -> new ProductRow(p).getStock() < 5).count());
        return "admin/products";
    }

    /**
     * Chuẩn bị biểu mẫu tạo sản phẩm với danh mục đang được phép kinh doanh.
     */
    //admin/products/new phương thức get
    //model là gì, truyền mà class model để làm gì
    @GetMapping("/new")
    public String createForm(Model model) {
        model.addAttribute("pageTitle", "Thêm sản phẩm mới");
        model.addAttribute("isEdit", false);
        model.addAttribute("product", new Product());
        model.addAttribute("categories", productService.findVisibleCategories().stream()
                .filter(category -> category.getStatus() == CategoryStatus.VISIBLE).toList());
        model.addAttribute("sizes", STANDARD_SIZES);
        model.addAttribute("colors", STANDARD_COLORS);
        model.addAttribute("selectedSizes", java.util.List.of("M"));
        model.addAttribute("selectedColors", java.util.List.of("Đen"));
        return "admin/product-form";
    }

    /**
     * Tạo sản phẩm và phản hồi kết quả qua thông báo trên trang quản trị.
     */
    @PostMapping("/new")
    @Transactional
    public String create(@RequestParam String name,
                         @RequestParam Long categoryId,
                         @RequestParam Gender gender,
                         @RequestParam java.math.BigDecimal price,
                         @RequestParam(required = false) java.math.BigDecimal salePrice,
                         @RequestParam(required = false) String description,
                         @RequestParam(required = false) String imageUrl,
                         @RequestParam(value = "image", required = false) MultipartFile image,
                         @RequestParam(name = "sizes") java.util.List<String> sizes,
                         @RequestParam(name = "colors") java.util.List<String> colors,
                         @RequestParam(name = "selectedVariants", required = false) java.util.List<String> selectedVariants,
                         @RequestParam(defaultValue = "0") int stockQuantity,
                         RedirectAttributes redirectAttributes) {
        Product product = createProductInternal(
                name, categoryId, gender, price, salePrice, description,
                imageUrl, image, sizes, colors, selectedVariants, stockQuantity);
        redirectAttributes.addFlashAttribute("savedImageUrl", product.getImageUrl());
        redirectAttributes.addFlashAttribute("successMessage",
                "Đã thêm sản phẩm \"" + product.getName() + "\" với " + product.getVariants().size() + " biến thể thành công.");
        return "redirect:/admin/products";
    }

    /**
     * Tạo sản phẩm qua API và trả lỗi dữ liệu đầu vào dưới dạng phản hồi 400.
     */
    @PostMapping(value = "/new", headers = "Accept=application/json")
    @ResponseBody
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<Map<String, Object>> createJson(@RequestParam String name,
                                                          @RequestParam Long categoryId,
                                                          @RequestParam Gender gender,
                                                          @RequestParam java.math.BigDecimal price,
                                                          @RequestParam(required = false) java.math.BigDecimal salePrice,
                                                          @RequestParam(required = false) String description,
                                                          @RequestParam(required = false) String imageUrl,
                                                          @RequestParam(value = "image", required = false) MultipartFile image,
                                                          @RequestParam(name = "sizes") java.util.List<String> sizes,
                                                          @RequestParam(name = "colors") java.util.List<String> colors,
                                                          @RequestParam(name = "selectedVariants", required = false) java.util.List<String> selectedVariants,
                                                          @RequestParam(defaultValue = "0") int stockQuantity) {
        try {
            // 1. Dùng chung quy tắc tạo sản phẩm với biểu mẫu quản trị.
            Product product = createProductInternal(
                    name, categoryId, gender, price, salePrice, description,
                    imageUrl, image, sizes, colors, selectedVariants, stockQuantity);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "id", product.getId(),
                    "name", product.getName(),
                    "imageUrl", product.getImageUrl(),
                    "variantCount", product.getVariants().size(),
                    "message", "Đã thêm sản phẩm \"" + product.getName() + "\" thành công."
            ));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", e.getMessage()
            ));
        }
    }


    /**
     * Tạo sản phẩm cùng các biến thể được chọn từ tổ hợp size và màu.
     * Giá gốc và giá khuyến mãi phải chia hết cho 1.000; giá bán không vượt giá gốc.
     *
     * @throws IllegalArgumentException nếu danh mục hoặc thông tin sản phẩm không hợp lệ
     */
    private Product createProductInternal(String name,
                                          Long categoryId,
                                          Gender gender,
                                          java.math.BigDecimal price,
                                          java.math.BigDecimal salePrice,
                                          String description,
                                          String imageUrl,
                                          MultipartFile image,
                                          List<String> sizes,
                                          List<String> colors,
                                          List<String> selectedVariants,
                                          int stockQuantity) {
        // 1. Kiểm tra danh mục và chuẩn hóa ảnh trước khi xác thực dữ liệu sản phẩm.
        Category category = productService.findCategoryOptional(categoryId)
                .orElseThrow(() -> new IllegalArgumentException("Danh mục không tồn tại"));

        String resolvedImageUrl = resolveProductImageUrl(image, imageUrl, null);

        if (category.getStatus() != CategoryStatus.VISIBLE || sizes.isEmpty() || colors.isEmpty()
                || selectedVariants == null || selectedVariants.isEmpty()
                || name == null || name.isBlank()
                || description == null || description.isBlank()
                || resolvedImageUrl == null || resolvedImageUrl.isBlank()
                || price == null || price.signum() <= 0
                || price.remainder(java.math.BigDecimal.valueOf(1000)).signum() != 0
                || (salePrice != null
                && salePrice.remainder(java.math.BigDecimal.valueOf(1000)).signum() != 0)
                || (salePrice != null
                && (salePrice.signum() < 0 || salePrice.compareTo(price) > 0))) {
            throw new IllegalArgumentException("Thông tin sản phẩm không hợp lệ hoặc chưa chọn biến thể");
        }

        // 2. Lưu thông tin sản phẩm để có ID cấp mã SKU cho từng biến thể.
        if (salePrice == null) {
            salePrice = price;
        }

        Product product = new Product();
        product.setName(name.trim());
        product.setCategory(category);
        product.setGender(gender);
        product.setPrice(price);
        product.setSalePrice(salePrice);
        product.setDescription(description.trim());
        product.setImageUrl(resolvedImageUrl);
        product.setStatus(ProductStatus.ACTIVE);
        /** saveAndFlush để lưu sản phẩm vào db để tạo được SKU cho biến thể **/
        productService.saveAndFlush(product);

        if (!product.getImageUrl().isBlank()) {
            product.getImages().add(new ProductImage(product, product.getImageUrl(), true, 0));
        }

        // 3. Chỉ tạo biến thể đã chọn trong tổ hợp size và màu, tồn ban đầu không âm.
        Set<String> chosenSet = new HashSet<>();
        for (String sv : selectedVariants) {
            if (sv != null && !sv.isBlank()) {
                chosenSet.add(sv.trim().toUpperCase());
            }
        }

        int variantIndex = 1;
        for (String size : sizes) {
            for (String color : colors) {
                String pairKey = size.trim().toUpperCase() + "___" + color.trim().toUpperCase();
                if (chosenSet.contains(pairKey)) {
                    ProductVariant variant = new ProductVariant();
                    variant.setProduct(product);
                    variant.setSize(size.trim());
                    variant.setColor(color.trim());
                    variant.setSku(String.format("PRD-%05d-%03d", product.getId(), variantIndex++));
                    variant.setStockQuantity(Math.max(0, stockQuantity));
                    variant.setStatus(VariantStatus.ACTIVE);
                    product.getVariants().add(variant);
                }
            }
        }
        productService.save(product);
        //
        searchService.indexProductAsync(product.getId());
        return product;
    }

    /**
     * Mở biểu mẫu chỉnh sửa và giữ lại các size, màu đang có trên sản phẩm.
     */
    @GetMapping("/edit/{id}")
    public String editForm(@PathVariable Long id, Model model, RedirectAttributes redirectAttributes) {
        Product product = productService.findByIdWithDetails(id).orElse(null);
        if (product == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy sản phẩm có mã #" + id);
            return "redirect:/admin/products";
        }

        // 1. Ưu tiên biến thể đang bán; vẫn giữ lựa chọn cũ nếu hiện không có biến thể hoạt động.
        java.util.List<String> productSizes = product.getVariants().stream()
                .filter(v -> v.getStatus() == VariantStatus.ACTIVE)
                .map(ProductVariant::getSize)
                .distinct()
                .toList();
        if (productSizes.isEmpty()) {
            productSizes = product.getVariants().stream()
                    .map(ProductVariant::getSize)
                    .distinct()
                    .toList();
        }

        java.util.List<String> productColors = product.getVariants().stream()
                .filter(v -> v.getStatus() == VariantStatus.ACTIVE)
                .map(ProductVariant::getColor)
                .distinct()
                .toList();
        if (productColors.isEmpty()) {
            productColors = product.getVariants().stream()
                    .map(ProductVariant::getColor)
                    .distinct()
                    .toList();
        }

        // 2. Bổ sung size và màu riêng của sản phẩm để biểu mẫu không làm mất dữ liệu.
        java.util.List<String> allSizes = new java.util.ArrayList<>(STANDARD_SIZES);
        for (String s : productSizes) {
            if (!allSizes.contains(s)) {
                allSizes.add(s);
            }
        }

        java.util.List<String> allColors = new java.util.ArrayList<>(STANDARD_COLORS);
        for (String c : productColors) {
            if (!allColors.contains(c)) {
                allColors.add(c);
            }
        }

        // 3. Cấp các lựa chọn và khóa biến thể đang bán cho giao diện chỉnh sửa.
        model.addAttribute("pageTitle", "Chỉnh sửa sản phẩm");
        model.addAttribute("isEdit", true);
        model.addAttribute("product", product);
        model.addAttribute("categories", productService.allCategories());
        model.addAttribute("sizes", allSizes);
        model.addAttribute("colors", allColors);
        model.addAttribute("selectedSizes", productSizes);
        model.addAttribute("selectedColors", productColors);
        java.util.List<String> activeVariantKeys = product.getVariants().stream()
                .filter(v -> v.getStatus() == VariantStatus.ACTIVE)
                .map(v -> v.getSize().trim() + "___" + v.getColor().trim())
                .toList();
        model.addAttribute("activeVariantKeys", activeVariantKeys);
        return "admin/product-form";
    }

    /**
     * Cập nhật thông tin sản phẩm và biến thể, sau đó thông báo kết quả quản trị.
     */
    @PostMapping("/edit/{id}")
    @org.springframework.transaction.annotation.Transactional
    public String update(@PathVariable Long id,
                         @RequestParam String name,
                         @RequestParam Long categoryId,
                         @RequestParam Gender gender,
                         @RequestParam java.math.BigDecimal price,
                         @RequestParam(required = false) java.math.BigDecimal salePrice,
                         @RequestParam(required = false) String description,
                         @RequestParam(required = false) String imageUrl,
                         @RequestParam(value = "image", required = false) MultipartFile image,
                         @RequestParam(name = "sizes") java.util.List<String> sizes,
                         @RequestParam(name = "colors") java.util.List<String> colors,
                         @RequestParam(name = "selectedVariants", required = false) java.util.List<String> selectedVariants,
                         RedirectAttributes redirectAttributes) {
        // 1. Từ chối cập nhật nếu sản phẩm không còn tồn tại.
        Product product = productService.findByIdWithDetails(id).orElse(null);
        if (product == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy sản phẩm có mã #" + id);
            return "redirect:/admin/products";
        }

        // 2. Cập nhật qua nghiệp vụ dùng chung và phản hồi kết quả cho quản trị viên.
        updateProductInternal(
                product, name, categoryId, gender, price, salePrice,
                description, imageUrl, image, sizes, colors, selectedVariants);

        redirectAttributes.addFlashAttribute("savedImageUrl", product.getImageUrl());
        redirectAttributes.addFlashAttribute("successMessage",
                "Đã cập nhật sản phẩm \"" + product.getName() + "\" thành công.");
        return "redirect:/admin/products";
    }

    /**
     * Cập nhật sản phẩm qua API và trả lỗi xác thực dưới dạng phản hồi 400.
     */
    @PostMapping(value = "/edit/{id}", headers = "Accept=application/json")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> updateJson(@PathVariable Long id,
                                                          @RequestParam String name,
                                                          @RequestParam Long categoryId,
                                                          @RequestParam Gender gender,
                                                          @RequestParam BigDecimal price,
                                                          @RequestParam(required = false) java.math.BigDecimal salePrice,
                                                          @RequestParam(required = false) String description,
                                                          @RequestParam(required = false) String imageUrl,
                                                          @RequestParam(value = "image", required = false) MultipartFile image,
                                                          @RequestParam(name = "sizes") java.util.List<String> sizes,
                                                          @RequestParam(name = "colors") java.util.List<String> colors,
                                                          @RequestParam(name = "selectedVariants", required = false) java.util.List<String> selectedVariants) {
        // 1. Xác minh sản phẩm trước khi chạy nghiệp vụ cập nhật.
        Product product = productService.findByIdWithDetails(id).orElse(null);
        if (product == null) {
            return ResponseEntity.status(404).body(Map.of(
                    "success", false,
                    "message", "Không tìm thấy sản phẩm có mã #" + id
            ));
        }

        try {
            // 2. Cập nhật và trả dữ liệu mới; lỗi quy tắc được phản hồi bằng mã 400.
            updateProductInternal(
                    product, name, categoryId, gender, price, salePrice,
                    description, imageUrl, image, sizes, colors, selectedVariants);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "id", product.getId(),
                    "name", product.getName(),
                    "imageUrl", product.getImageUrl(),
                    "message", "Đã cập nhật sản phẩm \"" + product.getName() + "\" thành công."
            ));
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", e.getMessage()
            ));
        }
    }

    /**
     * Cập nhật thông tin sản phẩm và đồng bộ trạng thái các cặp size - màu đã chọn.
     * Giá bán phải chia hết cho 1.000 và không cao hơn giá gốc.
     *
     * @throws IllegalArgumentException nếu danh mục hoặc dữ liệu sản phẩm không hợp lệ
     */
    private void updateProductInternal(Product product,
                                       String name,
                                       Long categoryId,
                                       Gender gender,
                                       java.math.BigDecimal price,
                                       java.math.BigDecimal salePrice,
                                       String description,
                                       String imageUrl,
                                       MultipartFile image,
                                       java.util.List<String> sizes,
                                       java.util.List<String> colors,
                                       java.util.List<String> selectedVariants) {
        // 1. Kiểm tra danh mục, ảnh và các ràng buộc giá trước khi cập nhật.
        Category category = productService.findCategoryOptional(categoryId)
                .orElseThrow(() -> new IllegalArgumentException("Danh mục không tồn tại"));

        String resolvedImageUrl = resolveProductImageUrl(image, imageUrl, product.getImageUrl());
        if (sizes.isEmpty() || colors.isEmpty()
                || selectedVariants == null || selectedVariants.isEmpty()
                || name == null || name.isBlank()
                || description == null || description.isBlank()
                || resolvedImageUrl == null || resolvedImageUrl.isBlank()
                || price == null || price.signum() <= 0
                || price.remainder(java.math.BigDecimal.valueOf(1000)).signum() != 0
                || (salePrice != null
                && salePrice.remainder(java.math.BigDecimal.valueOf(1000)).signum() != 0)
                || (salePrice != null
                && (salePrice.signum() < 0 || salePrice.compareTo(price) > 0))) {
            throw new IllegalArgumentException("Thông tin sản phẩm không hợp lệ hoặc chưa chọn biến thể");
        }

        if (salePrice == null) {
            salePrice = price;
        }

        // 2. Cập nhật thông tin chính và đồng bộ ảnh đại diện.
        product.setName(name.trim());
        product.setCategory(category);
        product.setGender(gender);
        product.setPrice(price);
        product.setSalePrice(salePrice);
        product.setDescription(description.trim());
        product.setImageUrl(resolvedImageUrl);

        // Cập nhật ảnh chính
        if (!product.getImages().isEmpty()) {
            ProductImage primary = product.getImages().stream()
                    .filter(ProductImage::isThumbnail)
                    .findFirst()
                    .orElse(product.getImages().get(0));
            primary.setImageUrl(resolvedImageUrl);
        } else {
            product.getImages().add(new ProductImage(product, resolvedImageUrl, true, 0));
        }

        // 3. Kích hoạt cặp đã chọn, tạm dừng cặp bị bỏ chọn và thêm biến thể mới.
        // Cập nhật biến thể
        Set<String> desiredPairs = new HashSet<>();
        for (String sv : selectedVariants) {
            if (sv != null && !sv.isBlank()) {
                desiredPairs.add(sv.trim().toUpperCase());
            }
        }

        int maxVariantIndex = 0;
        for (ProductVariant v : product.getVariants()) {
            String pairKey = v.getSize().trim().toUpperCase() + "___" + v.getColor().trim().toUpperCase();
            if (desiredPairs.contains(pairKey)) {
                if (v.getStatus() == VariantStatus.INACTIVE) {
                    v.setStatus(VariantStatus.ACTIVE);
                }
            } else {
                v.setStatus(VariantStatus.INACTIVE);
            }

            try {
                if (v.getSku() != null && v.getSku().contains("-")) {
                    String[] parts = v.getSku().split("-");
                    int idx = Integer.parseInt(parts[parts.length - 1]);
                    if (idx > maxVariantIndex) maxVariantIndex = idx;
                }
            } catch (Exception ignored) {
            }
        }

        int nextIndex = maxVariantIndex + 1;
        for (String s : sizes) {
            String cleanSize = s.trim();
            for (String c : colors) {
                String cleanColor = c.trim();
                String pairKey = cleanSize.toUpperCase() + "___" + cleanColor.toUpperCase();
                if (desiredPairs.contains(pairKey)) {
                    boolean exists = product.getVariants().stream()
                            .anyMatch(v -> v.getSize().equalsIgnoreCase(cleanSize) && v.getColor().equalsIgnoreCase(cleanColor));
                    if (!exists) {
                        ProductVariant newVariant = new ProductVariant();
                        newVariant.setProduct(product);
                        newVariant.setSize(cleanSize);
                        newVariant.setColor(cleanColor);
                        newVariant.setSku(String.format("PRD-%05d-%03d", product.getId(), nextIndex++));
                        newVariant.setStockQuantity(0);
                        newVariant.setStatus(VariantStatus.ACTIVE);
                        product.getVariants().add(newVariant);
                    }
                }
            }
        }

        // 4. Lưu thay đổi và làm mới chỉ mục tìm kiếm sản phẩm.
        productService.save(product);
        searchService.indexProductAsync(product.getId());
    }

    /**
     * Ưu tiên ảnh tải lên, sau đó dùng URL nhập tay hoặc giữ URL cũ khi cập nhật.
     */
    private String resolveProductImageUrl(MultipartFile image, String imageUrl, String existingImageUrl) {
        if (image != null && !image.isEmpty()) {
            return cloudinaryService.uploadImage(image).secureUrl();
        }
        if (imageUrl != null && !imageUrl.isBlank()) {
            return imageUrl.trim();
        }
        if (existingImageUrl != null && !existingImageUrl.isBlank()) {
            return existingImageUrl.trim();
        }
        return null;
    }

    /**
     * Đổi trạng thái kinh doanh; không cho hiển thị sản phẩm thuộc danh mục đang ẩn.
     */
    @PostMapping("/{id}/toggle-status")
    @Transactional
    public String toggleStatus(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        Product product = productService.findById(id).orElse(null);
        if (product == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy sản phẩm.");
            return "redirect:/admin/products";
        }

        if (product.getStatus() == ProductStatus.ACTIVE) {
            product.setStatus(ProductStatus.INACTIVE);
            productService.save(product);
            searchService.indexProductAsync(product.getId());
            redirectAttributes.addFlashAttribute("successMessage",
                    "Đã ẩn sản phẩm \"" + product.getName() + "\" (Chuyển sang trạng thái Tạm dừng).");
        } else {
            if (product.getCategory().getStatus() == CategoryStatus.HIDDEN) {
                redirectAttributes.addFlashAttribute("errorMessage",
                        "Không thể hiển thị sản phẩm \"" + product.getName() + "\" vì danh mục \""
                                + product.getCategory().getName() + "\" đang bị ẩn. Vui lòng hiện danh mục trước.");
                return "redirect:/admin/products";
            }
            product.setStatus(ProductStatus.ACTIVE);
            productService.save(product);
            searchService.indexProductAsync(product.getId());
            redirectAttributes.addFlashAttribute("successMessage",
                    "Đã hiển thị sản phẩm \"" + product.getName() + "\" (Chuyển sang trạng thái Hoạt động).");
        }
        return "redirect:/admin/products";
    }

    /**
     * Xóa sản phẩm cùng các liên kết phụ khi chưa phát sinh đơn hàng.
     */
    @PostMapping("/delete/{id}")
    @Transactional
    public String delete(@PathVariable Long id, RedirectAttributes redirectAttributes) {
        // 1. Tìm sản phẩm và chặn xóa nếu đã được ghi nhận trong đơn hàng.
        Product product = productService.findById(id).orElse(null);
        if (product == null) {
            redirectAttributes.addFlashAttribute("errorMessage", "Không tìm thấy sản phẩm cần xóa.");
            return "redirect:/admin/products";
        }

        long orderItemCount = productService.countOrderItems(id);
        if (orderItemCount > 0) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Không thể xóa sản phẩm \"" + product.getName() + "\" vì đã có "
                            + orderItemCount + " đơn hàng liên kết trong hệ thống. Để ngừng kinh doanh sản phẩm này, vui lòng sử dụng chức năng \"Ẩn sản phẩm\".");
            return "redirect:/admin/products";
        }

        // 2. Dọn các liên kết phụ rồi xóa sản phẩm và khỏi chỉ mục tìm kiếm.
        String productName = product.getName();
        try {
            productService.deleteRelations(id);

            productService.delete(product);
            searchService.removeProductAsync(id);

            redirectAttributes.addFlashAttribute("successMessage",
                    "Đã xóa vĩnh viễn sản phẩm \"" + productName + "\" khỏi cơ sở dữ liệu thành công!");
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("errorMessage",
                    "Không thể xóa sản phẩm \"" + productName + "\": " + e.getMessage());
        }

        return "redirect:/admin/products";
    }

    /**
     * Chiếu dữ liệu sản phẩm thành các trường phục vụ bảng quản trị.
     */
    public static class ProductRow {
        private final Product product;

        public ProductRow(Product product) {
            this.product = product;
        }

        private static String format(java.math.BigDecimal value) {
            return NumberFormat.getNumberInstance(new Locale("vi", "VN")).format(value);
        }

        public Long getId() {
            return product.getId();
        }

        public String getCode() {
            return String.format("#PRD-%03d", product.getId());
        }

        public String getName() {
            return product.getName();
        }

        public String getCategoryName() {
            return product.getCategory().getName();
        }

        public String getImageUrl() {
            if (product.getImageUrl() != null && !product.getImageUrl().isBlank()) return product.getImageUrl();
            return product.getImages().stream().findFirst().map(i -> i.getImageUrl()).orElse("");
        }

        public String getPrice() {
            return format(product.getCurrentPrice()) + " đ";
        }

        public String getOriginalPrice() {
            return product.isOnSale() ? format(product.getPrice()) + " đ" : "";
        }

        public int getStock() {
            return product.getVariants().stream().mapToInt(ProductVariant::getStockQuantity).sum();
        }

        public long getInventoryValue() {
            return product.getCurrentPrice().multiply(java.math.BigDecimal.valueOf(getStock())).longValue();
        }

        public boolean isActive() {
            return product.getStatus() == ProductStatus.ACTIVE;
        }

        public String getStatus() {
            return product.getStatus() == ProductStatus.ACTIVE ? "Hoạt động" : "Tạm dừng";
        }

        public String getStatusClass() {
            return product.getStatus() == ProductStatus.ACTIVE ? "status-active" : "status-inactive";
        }

        public String getStockClass() {
            return getStock() < 5 ? "stock-low" : "stock-ok";
        }
    }
}
