package com.iuh.fashionshop.controller;

import com.iuh.fashionshop.model.Category;
import com.iuh.fashionshop.model.enums.CategoryStatus;
import com.iuh.fashionshop.service.AdminCategoryService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/categories")
public class AdminCategoryController {
    private final AdminCategoryService categoryService;

    public AdminCategoryController(AdminCategoryService categoryService) { this.categoryService = categoryService; }

    @GetMapping
    public String list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size,
                       @RequestParam(required = false) String keyword, @RequestParam(required = false) CategoryStatus status,
                       Model model) {
        int safePage = Math.max(0, page), safeSize = Math.min(Math.max(1, size), 50);
        String cleanKeyword = keyword == null || keyword.trim().isBlank() ? null : keyword.trim();
        Page<Category> categories = categoryService.search(cleanKeyword, status, PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "id")));
        var all = categoryService.findAll();
        long total = all.size(), visible = all.stream().filter(c -> c.getStatus() == CategoryStatus.VISIBLE).count();
        model.addAttribute("pageTitle", "Quản lý danh mục");
        model.addAttribute("categories", categories);
        model.addAttribute("keyword", cleanKeyword == null ? "" : cleanKeyword);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("categoryCount", total);
        model.addAttribute("visibleCategoryCount", visible);
        model.addAttribute("hiddenCategoryCount", total - visible);
        model.addAttribute("totalCategorizedProducts", all.stream().mapToLong(c -> c.getProducts() == null ? 0 : c.getProducts().size()).sum());
        model.addAttribute("allStatuses", CategoryStatus.values());
        return "admin/categories";
    }

    @PostMapping("/create")
    public String create(@RequestParam String name, @RequestParam(defaultValue = "VISIBLE") CategoryStatus status, RedirectAttributes redirect) {
        try { categoryService.create(name, status); redirect.addFlashAttribute("successMessage", "Thêm danh mục thành công!"); }
        catch (IllegalArgumentException e) { redirect.addFlashAttribute("errorMessage", e.getMessage()); }
        return "redirect:/admin/categories";
    }

    @PostMapping("/edit/{id}")
    public String edit(@PathVariable Long id, @RequestParam String name, @RequestParam CategoryStatus status, RedirectAttributes redirect) {
        try { categoryService.update(id, name, status); redirect.addFlashAttribute("successMessage", "Cập nhật danh mục #" + id + " thành công!"); }
        catch (IllegalArgumentException e) { redirect.addFlashAttribute("errorMessage", e.getMessage()); }
        return "redirect:/admin/categories";
    }

    @PostMapping("/hide/{id}")
    public String hide(@PathVariable Long id, RedirectAttributes redirect) { return changeStatus(id, CategoryStatus.HIDDEN, "ẩn", redirect); }

    @PostMapping("/show/{id}")
    public String show(@PathVariable Long id, RedirectAttributes redirect) { return changeStatus(id, CategoryStatus.VISIBLE, "hiển thị", redirect); }

    private String changeStatus(Long id, CategoryStatus status, String action, RedirectAttributes redirect) {
        try { Category c = categoryService.setStatus(id, status); redirect.addFlashAttribute("successMessage", "Đã " + action + " danh mục '" + c.getName() + "' thành công!"); }
        catch (IllegalArgumentException e) { redirect.addFlashAttribute("errorMessage", e.getMessage()); }
        return "redirect:/admin/categories";
    }

    @PostMapping("/delete/{id}")
    public String delete(@PathVariable Long id, RedirectAttributes redirect) {
        try { categoryService.delete(id); redirect.addFlashAttribute("successMessage", "Đã xóa danh mục thành công!"); }
        catch (IllegalArgumentException e) { redirect.addFlashAttribute("errorMessage", e.getMessage()); }
        return "redirect:/admin/categories";
    }
}
