package com.iuh.fashionshop.service;

import com.iuh.fashionshop.model.Category;
import com.iuh.fashionshop.model.Product;
import com.iuh.fashionshop.model.enums.CategoryStatus;
import com.iuh.fashionshop.model.enums.ProductStatus;
import com.iuh.fashionshop.repository.CategoryRepository;
import com.iuh.fashionshop.repository.ProductRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class AdminCategoryService {
    private final CategoryRepository categoryRepository;
    private final ProductRepository productRepository;
    private final ProductSearchService searchService;

    public AdminCategoryService(CategoryRepository categoryRepository, ProductRepository productRepository,
                                ProductSearchService searchService) {
        this.categoryRepository = categoryRepository;
        this.productRepository = productRepository;
        this.searchService = searchService;
    }

    @Transactional(readOnly = true)
    public Page<Category> search(String keyword, CategoryStatus status, Pageable pageable) {
        boolean hasKeyword = keyword != null && !keyword.trim().isBlank();
        String clean = hasKeyword ? keyword.trim() : null;
        if (hasKeyword && status != null) return categoryRepository.findByNameContainingIgnoreCaseAndStatus(clean, status, pageable);
        if (hasKeyword) return categoryRepository.findByNameContainingIgnoreCase(clean, pageable);
        if (status != null) return categoryRepository.findByStatus(status, pageable);
        return categoryRepository.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public List<Category> findAll() { return categoryRepository.findAll(); }

    @Transactional(readOnly = true)
    public long count() { return categoryRepository.count(); }

    @Transactional
    public void create(String name, CategoryStatus status) {
        String clean = name == null ? "" : name.trim();
        if (clean.isBlank()) throw new IllegalArgumentException("Tên danh mục không được để trống.");
        if (categoryRepository.existsByNameIgnoreCase(clean)) throw new IllegalArgumentException("Danh mục '" + clean + "' đã tồn tại.");
        Category category = new Category();
        category.setName(clean);
        category.setStatus(status == null ? CategoryStatus.VISIBLE : status);
        categoryRepository.save(category);
    }

    @Transactional
    public Category update(Long id, String name, CategoryStatus status) {
        Category category = categoryRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Không tìm thấy danh mục để cập nhật."));
        String clean = name == null ? "" : name.trim();
        if (clean.isBlank()) throw new IllegalArgumentException("Tên danh mục không được để trống.");
        if (categoryRepository.existsByNameIgnoreCaseAndIdNot(clean, id)) throw new IllegalArgumentException("Danh mục '" + clean + "' đã tồn tại.");
        CategoryStatus oldStatus = category.getStatus();
        category.setName(clean);
        category.setStatus(status == null ? CategoryStatus.VISIBLE : status);
        categoryRepository.save(category);
        syncProducts(category, oldStatus);
        return category;
    }

    @Transactional
    public Category setStatus(Long id, CategoryStatus status) {
        Category category = categoryRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Không tìm thấy danh mục."));
        CategoryStatus oldStatus = category.getStatus();
        category.setStatus(status);
        categoryRepository.save(category);
        syncProducts(category, oldStatus);
        return category;
    }

    @Transactional
    public void delete(Long id) {
        Category category = categoryRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Không tìm thấy danh mục cần xóa."));
        if (category.getProducts() != null && !category.getProducts().isEmpty()) throw new IllegalArgumentException("Không thể xóa danh mục đang có sản phẩm.");
        categoryRepository.delete(category);
    }

    private void syncProducts(Category category, CategoryStatus oldStatus) {
        if (category.getStatus() == CategoryStatus.HIDDEN) {
            List<Product> products = productRepository.findByCategoryId(category.getId());
            products.forEach(p -> p.setStatus(ProductStatus.INACTIVE));
            if (!products.isEmpty()) {
                productRepository.saveAll(products);
                searchService.removeByCategoryAsync(category.getId());
            }
        } else if (oldStatus == CategoryStatus.HIDDEN) {
            searchService.reindexAsync(false);
        }
    }
}
