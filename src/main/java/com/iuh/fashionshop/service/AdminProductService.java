package com.iuh.fashionshop.service;

import com.iuh.fashionshop.model.Category;
import com.iuh.fashionshop.model.Product;
import com.iuh.fashionshop.model.enums.CategoryStatus;
import com.iuh.fashionshop.model.enums.ProductStatus;
import com.iuh.fashionshop.repository.CategoryRepository;
import com.iuh.fashionshop.repository.ProductRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
public class AdminProductService {
    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;

    public AdminProductService(ProductRepository productRepository, CategoryRepository categoryRepository) {
        this.productRepository = productRepository;
        this.categoryRepository = categoryRepository;
    }

    @Transactional(readOnly = true)
    public List<Product> findAll() { return productRepository.findAll(); }

    public Optional<Product> findByIdWithDetails(Long id) { return productRepository.findByIdWithDetails(id); }
    public Optional<Product> findById(Long id) { return productRepository.findById(id); }
    public List<Category> allCategories() { return categoryRepository.findAll(); }

    @Transactional(readOnly = true)
    public Product findWithDetails(Long id) { return productRepository.findByIdWithDetails(id).orElse(null); }

    @Transactional(readOnly = true)
    public Product find(Long id) { return productRepository.findById(id).orElse(null); }

    @Transactional(readOnly = true)
    public List<Category> findCategories() { return categoryRepository.findAll(); }

    @Transactional(readOnly = true)
    public List<Category> findVisibleCategories() { return categoryRepository.findAll().stream().filter(c -> c.getStatus() == CategoryStatus.VISIBLE).toList(); }

    @Transactional(readOnly = true)
    public long countProducts() { return productRepository.count(); }
    public long count() { return productRepository.count(); }

    @Transactional(readOnly = true)
    public long countCategories() { return categoryRepository.count(); }

    public List<Product> allProducts() { return productRepository.findAll(); }

    @Transactional(readOnly = true)
    public long countOrderItems(Long id) { return productRepository.countOrderItemsByProductId(id); }

    @Transactional
    public void save(Product product) { productRepository.save(product); }

    @Transactional
    public void saveAndFlush(Product product) { productRepository.saveAndFlush(product); }

    @Transactional
    public void delete(Product product) { productRepository.delete(product); productRepository.flush(); }

    @Transactional
    public void deleteRelations(Long id) {
        productRepository.deleteWishlistItemsByProductId(id);
        productRepository.deleteCartItemsByProductId(id);
        productRepository.deleteStockHistoriesByProductId(id);
    }

    public Category findCategory(Long id) { return categoryRepository.findById(id).orElseThrow(() -> new IllegalArgumentException("Danh mục không tồn tại")); }
    public Optional<Category> findCategoryOptional(Long id) { return categoryRepository.findById(id); }

    public boolean isVisible(Category category) { return category.getStatus() == CategoryStatus.VISIBLE; }
}
