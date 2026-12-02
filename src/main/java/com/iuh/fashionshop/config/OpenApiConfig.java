package com.iuh.fashionshop.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * Cấu hình tài liệu REST API chuẩn OpenAPI 3.0 / Swagger UI.
 * Truy cập trực tiếp tại: http://localhost:8080/swagger-ui.html
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI fashionShopOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("FashionShop E-Commerce REST API")
                        .version("1.0.0")
                        .description("Tài liệu REST API cho hệ thống thương mại điện tử thời trang FashionShop (Lập trình WWW Java - IUH): Tìm kiếm thông minh 3 tầng, Trợ lý AI Chatbot (RAG + Tư vấn size), Báo cáo doanh thu & Xuất PDF tích hợp n8n, Quản lý kho hàng.")
                        .contact(new Contact()
                                .name("Nhóm phát triển FashionShop - IUH")
                                .email("fashionshop.iuh2026@gmail.com")))
                .servers(List.of(
                        new Server().url("http://localhost:8080").description("Môi trường phát triển cục bộ (Local)"),
                        new Server().url("https://fashion-ecommerce-springboot.onrender.com").description("Môi trường triển khai trực tuyến (Render)")
                ));
    }
}
