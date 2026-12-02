package com.iuh.fashionshop.service;

import com.iuh.fashionshop.dto.ProductDetailDto;
import com.iuh.fashionshop.dto.ProductDetailDto.VariantDto;
import com.iuh.fashionshop.model.enums.Gender;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bộ phân tích ngữ cảnh thông minh cho Chatbot FashionShop:
 * 1. Đọc linh hoạt mọi chiều cao (1m62, 1.62m, 162cm...), cân nặng (52kg, 52 ký...), giới tính, dáng người, sở thích form.
 * 2. Tự động quy đổi sang Size chuẩn (S, M, L, XL, XXL) theo bảng size Nam/Nữ Việt Nam mà không cần lưu cứng số đo trong CSDL.
 * 3. Gộp ngữ cảnh từ lịch sử hội thoại nhiều lượt (Multi-turn Memory): VD lượt 1 nói "1m62", lượt 2 nói "nữ 52kg" -> tự ghép đủ 1m62 + 52kg + Nữ.
 * 4. Nhận diện đa dạng ngữ cảnh mua sắm: công sở, đi tiệc, du lịch/biển, đi học, thể thao, trời lạnh, tặng quà, phối đồ, che khuyết điểm dáng người.
 * 5. Chấm điểm & lọc sản phẩm thực tế trong kho theo: giới tính + tồn kho đúng size gợi ý + ngữ cảnh + từ khóa.
 */
public class ChatbotContextAnalyzer {

    public record ChatTurn(String role, String content) {}

    public enum FitPreference {
        REGULAR, SLIM, RELAXED
    }

    public enum BodyShape {
        NONE, PETITE, CURVY, SLIM_TALL
    }

    public enum FashionContext {
        NONE("Chung", ""),
        OFFICE("Đi làm / Công sở", "Ưu tiên phong cách lịch sự, thanh lịch, dễ mặc đi làm hoặc gặp đối tác."),
        PARTY_DATE("Đi tiệc / Đám cưới / Hẹn hò", "Ưu tiên trang phục nổi bật, sang trọng, tôn dáng và tinh tế."),
        BEACH_TRAVEL("Đi biển / Du lịch / Dạo phố", "Ưu tiên chất liệu thoáng mát (cotton, linen, lụa), thoải mái vận động và lên ảnh đẹp."),
        SCHOOL_DAILY("Đi học / Mặc hằng ngày", "Ưu tiên đồ trẻ trung, năng động, dễ phối và thoải mái cả ngày."),
        SPORT_GYM("Thể thao / Tập gym", "Ưu tiên chất liệu co giãn, thấm hút mồ hôi, hỗ trợ vận động tốt."),
        COLD_WEATHER("Trời lạnh / Đi Đà Lạt / Giữ ấm", "Ưu tiên áo khoác, hoodie, nỉ, len hoặc trang phục dài tay giữ ấm tốt."),
        GIFT("Mua làm quà tặng", "Ưu tiên mẫu dễ mặc, màu trung tính/an toàn, còn nhiều size hoặc dễ đổi size trong 7 ngày."),
        STYLING_MATCH("Phối đồ / Mix & Match", "Gợi ý các món phối hợp hài hòa về màu sắc và tỷ lệ trang phục."),
        BODY_FLATTER("Tư vấn tôn dáng / Che khuyết điểm", "Ưu tiên form dáng và màu sắc giúp cân đối tỷ lệ cơ thể, che khuyết điểm tự nhiên.");

        private final String displayName;
        private final String advisorGuidance;

        FashionContext(String displayName, String advisorGuidance) {
            this.displayName = displayName;
            this.advisorGuidance = advisorGuidance;
        }

        public String displayName() {
            return displayName;
        }

        public String advisorGuidance() {
            return advisorGuidance;
        }
    }

    public enum StylingTarget {
        ANY, TOP, BOTTOM, OUTERWEAR
    }

    public record SizeAdvice(
            String primarySize,
            List<String> recommendedSizes,
            String explanation,
            boolean missingWeight,
            boolean missingHeight,
            boolean missingGender
    ) {
        public String sizeListText() {
            return String.join(", ", recommendedSizes);
        }
    }

    public record AnalyzedContext(
            Integer heightCm,
            Integer weightKg,
            Gender gender,
            FitPreference fitPreference,
            BodyShape bodyShape,
            FashionContext fashionContext,
            StylingTarget stylingTarget,
            SizeAdvice sizeAdvice,
            boolean bodyMentionedInCurrentTurn,
            boolean contextMentionedInCurrentTurn,
            boolean followUpTurn
    ) {
        public boolean hasBodyMeasurement() {
            return heightCm != null || weightKg != null;
        }

        public boolean hasSizeAdvice() {
            return sizeAdvice != null && !sizeAdvice.recommendedSizes().isEmpty();
        }
    }

    private static final List<String> SIZE_ORDER = List.of("S", "M", "L", "XL", "XXL");

    // Chiều cao: 1m62, 1m 62, 1m6, 1.62m, 1,62m, 162cm, cao 162
    private static final Pattern HEIGHT_M_PATTERN = Pattern.compile("(?<![\\d.,])1\\s*m\\s*(\\d{1,2})(?!\\d)");
    private static final Pattern HEIGHT_DECIMAL_M_PATTERN = Pattern.compile("(?<![\\d.,])1[.,](\\d{1,2})\\s*m\\b");
    private static final Pattern HEIGHT_CM_PATTERN = Pattern.compile("(?<![\\d.,])(1\\d{2}|20\\d)\\s*cm\\b");
    private static final Pattern HEIGHT_KEYWORD_PATTERN = Pattern.compile("\\b(?:cao|chieu cao)\\s*(?:khoang|tam)?\\s*(1\\d{2}|20\\d)\\b");

    // Cân nặng: 52kg, 52 ky, 52 ki, 52 can, nang 52
    private static final Pattern WEIGHT_UNIT_PATTERN = Pattern.compile("(?<![\\d.,])(\\d{2,3})(?:[.,]\\d)?\\s*(?:kg|ky|ki|can)\\b");
    private static final Pattern WEIGHT_KEYWORD_PATTERN = Pattern.compile("\\b(?:nang|can nang)\\s*(?:khoang|tam)?\\s*(\\d{2,3})(?:[.,]\\d)?\\b");

    // =========================================================================
    // 1. PHÂN TÍCH CÂU HỎI HIỆN TẠI + LỊCH SỬ HỘI THOẠI (MULTI-TURN)
    // =========================================================================

    public AnalyzedContext analyze(String currentMessage, List<ChatTurn> history) {
        String rawCur = currentMessage == null ? "" : currentMessage.trim();
        String normCur = stripAccents(rawCur);

        Integer curHeight = extractHeightCm(normCur);
        Integer curWeight = extractWeightKg(normCur);
        Gender curGender = extractGender(rawCur, normCur);
        FitPreference curFit = extractFitPreference(normCur);
        BodyShape curShape = extractBodyShape(normCur);
        FashionContext curFashionCtx = extractFashionContext(normCur, curShape);
        StylingTarget curStylingTarget = curFashionCtx == FashionContext.STYLING_MATCH
                ? extractStylingTarget(normCur)
                : StylingTarget.ANY;

        boolean bodyInCurrent = curHeight != null || curWeight != null || curShape != BodyShape.NONE
                || isBodySizeFollowUp(normCur);
        boolean ctxInCurrent = curFashionCtx != FashionContext.NONE;

        Integer height = curHeight;
        Integer weight = curWeight;
        Gender gender = curGender;
        FitPreference fit = curFit;
        BodyShape shape = curShape;
        FashionContext fashionCtx = curFashionCtx;
        StylingTarget stylingTarget = curStylingTarget;
        boolean followUp = false;

        // Chỉ kế thừa số đo / giới tính / ngữ cảnh từ các lượt user gần nhất khi câu hiện tại là câu nối tiếp hoặc đang thiếu thông tin
        if (history != null && !history.isEmpty()) {
            for (int i = history.size() - 1; i >= 0; i--) {
                ChatTurn turn = history.get(i);
                if (turn == null || turn.content() == null || turn.content().isBlank()) continue;
                if (!"user".equalsIgnoreCase(turn.role())) continue;

                String rawPrev = turn.content().trim();
                String normPrev = stripAccents(rawPrev);

                if (height == null) {
                    Integer h = extractHeightCm(normPrev);
                    if (h != null) {
                        height = h;
                        followUp = true;
                    }
                }
                if (weight == null) {
                    Integer w = extractWeightKg(normPrev);
                    if (w != null) {
                        weight = w;
                        followUp = true;
                    }
                }
                if (gender == null) {
                    Gender g = extractGender(rawPrev, normPrev);
                    if (g != null) {
                        gender = g;
                        followUp = true;
                    }
                }
                if (fit == FitPreference.REGULAR) {
                    FitPreference f = extractFitPreference(normPrev);
                    if (f != FitPreference.REGULAR) {
                        fit = f;
                    }
                }
                if (shape == BodyShape.NONE) {
                    BodyShape s = extractBodyShape(normPrev);
                    if (s != BodyShape.NONE) {
                        shape = s;
                    }
                }
                if (fashionCtx == FashionContext.NONE && (bodyInCurrent || isFollowUpMessage(normCur))) {
                    FashionContext fc = extractFashionContext(normPrev, shape);
                    if (fc != FashionContext.NONE) {
                        fashionCtx = fc;
                        if (fc == FashionContext.STYLING_MATCH) {
                            stylingTarget = extractStylingTarget(normPrev);
                        }
                        followUp = true;
                    }
                }
            }
        }

        // Nếu câu hiện tại chứa gender hoặc số đo nối tiếp (ví dụ lượt 1 hỏi "tôi cao 1m62", lượt 2 nhắn "nữ 52kg")
        boolean effectiveBodyInCurrent = bodyInCurrent || (curGender != null && (height != null || weight != null));
        SizeAdvice sizeAdvice = (height != null || weight != null)
                ? recommendSize(height, weight, gender, fit, shape)
                : null;

        return new AnalyzedContext(
                height, weight, gender, fit, shape, fashionCtx, stylingTarget,
                sizeAdvice, effectiveBodyInCurrent, ctxInCurrent, followUp
        );
    }

    // =========================================================================
    // 2. QUY ĐỔI CHIỀU CAO & CÂN NẶNG -> SIZE CHUẨN (NAM / NỮ / CHƯA RÕ)
    // =========================================================================

    public SizeAdvice recommendSize(Integer heightCm, Integer weightKg, Gender gender,
                                    FitPreference fit, BodyShape shape) {
        if (heightCm == null && weightKg == null) {
            return null;
        }

        boolean missingWeight = (weightKg == null);
        boolean missingHeight = (heightCm == null);
        boolean missingGender = (gender == null);

        // Trường hợp 1: Chỉ có chiều cao (VD: "Tôi cao 1m62 tư vấn đồ phù hợp")
        if (missingWeight) {
            int hIdx = heightToSizeIndex(heightCm, gender);
            String base = SIZE_ORDER.get(hIdx);
            Set<String> range = new LinkedHashSet<>();
            if (gender == null) {
                // Chưa biết giới tính & cân nặng -> gợi ý khoảng 2 size phổ biến nhất
                if (hIdx == 0) {
                    range.add("S");
                    range.add("M");
                } else if (hIdx >= SIZE_ORDER.size() - 1) {
                    range.add("XL");
                    range.add("XXL");
                } else if (heightCm <= 165) {
                    range.add("S");
                    range.add("M");
                } else {
                    range.add(base);
                    range.add(SIZE_ORDER.get(Math.min(hIdx + 1, SIZE_ORDER.size() - 1)));
                }
            } else {
                range.add(base);
                if (fit == FitPreference.RELAXED || shape == BodyShape.CURVY) {
                    range.add(SIZE_ORDER.get(Math.min(hIdx + 1, SIZE_ORDER.size() - 1)));
                } else if (hIdx > 0 && heightCm <= 165) {
                    range.add(SIZE_ORDER.get(hIdx - 1));
                } else if (hIdx + 1 < SIZE_ORDER.size()) {
                    range.add(SIZE_ORDER.get(hIdx + 1));
                }
            }
            List<String> recList = new ArrayList<>(range);
            StringBuilder exp = new StringBuilder();
            exp.append("Với chiều cao **").append(formatHeight(heightCm)).append("**");
            if (gender == Gender.FEMALE) exp.append(" (form Nữ)");
            else if (gender == Gender.MALE) exp.append(" (form Nam)");
            exp.append(", khoảng size phổ biến nhất là **").append(String.join(" hoặc ", recList)).append("**.");
            if (missingGender) {
                exp.append(" Vì bạn chưa cho biết **cân nặng** và tìm **đồ Nam hay Nữ**, shop tạm lọc các mẫu còn sẵn size ")
                        .append(String.join("/", recList)).append(" để bạn tham khảo trước.");
            } else {
                exp.append(" Bạn cho shop biết thêm **cân nặng (kg)** để chốt chuẩn xác 1 size duy nhất nhé.");
            }
            return new SizeAdvice(recList.get(0), recList, exp.toString(), true, false, missingGender);
        }

        // Trường hợp 2: Có cân nặng (và có thể có cả chiều cao)
        int wIdx = weightToSizeIndex(weightKg, gender);
        int hIdx = (heightCm != null) ? heightToSizeIndex(heightCm, gender) : wIdx;

        // Nguyên tắc thời trang: lấy size lớn hơn giữa chiều cao và cân nặng để tránh bị chật/ngắn
        int primaryIdx = Math.max(wIdx, hIdx);
        if (fit == FitPreference.RELAXED && primaryIdx + 1 < SIZE_ORDER.size()) {
            primaryIdx++;
        } else if (fit == FitPreference.SLIM && primaryIdx > Math.min(wIdx, hIdx)) {
            primaryIdx = Math.min(wIdx, hIdx);
        }

        String primary = SIZE_ORDER.get(primaryIdx);
        Set<String> rec = new LinkedHashSet<>();
        rec.add(primary);

        StringBuilder exp = new StringBuilder();
        exp.append("Với số đo ");
        if (gender == Gender.FEMALE) exp.append("**Nữ** ");
        else if (gender == Gender.MALE) exp.append("**Nam** ");
        if (heightCm != null) exp.append("cao **").append(formatHeight(heightCm)).append("**, ");
        exp.append("nặng **").append(weightKg).append("kg**");
        exp.append(" ➔ Size chuẩn nhất là **Size ").append(primary).append("**");

        if (heightCm != null && Math.abs(wIdx - hIdx) >= 1) {
            String alt = SIZE_ORDER.get(Math.min(wIdx, hIdx));
            if (!alt.equals(primary)) {
                rec.add(alt);
                exp.append(" (nếu thích mặc ôm gọn hơn có thể cân nhắc **Size ").append(alt).append("**)");
            }
        } else if (shape == BodyShape.CURVY && primaryIdx + 1 < SIZE_ORDER.size()) {
            String comfort = SIZE_ORDER.get(primaryIdx + 1);
            rec.add(comfort);
            exp.append(" (nếu muốn thoải mái, che vòng bụng tốt hơn có thể chọn **Size ").append(comfort).append("**)");
        }
        exp.append(".");

        return new SizeAdvice(primary, new ArrayList<>(rec), exp.toString(), false, missingHeight, missingGender);
    }

    private int weightToSizeIndex(int kg, Gender gender) {
        if (gender == Gender.MALE) {
            if (kg < 57) return 0;      // S
            if (kg <= 65) return 1;     // M
            if (kg <= 74) return 2;     // L
            if (kg <= 83) return 3;     // XL
            return 4;                   // XXL
        }
        // Mặc định hoặc Nữ
        if (kg < 46) return 0;          // S
        if (kg <= 53) return 1;         // M
        if (kg <= 61) return 2;         // L
        if (kg <= 70) return 3;         // XL
        return 4;                       // XXL
    }

    private int heightToSizeIndex(int cm, Gender gender) {
        if (gender == Gender.MALE) {
            if (cm < 165) return 0;     // S
            if (cm <= 171) return 1;    // M
            if (cm <= 177) return 2;    // L
            if (cm <= 183) return 3;    // XL
            return 4;                   // XXL
        }
        // Mặc định hoặc Nữ
        if (cm < 156) return 0;         // S
        if (cm <= 163) return 1;        // M
        if (cm <= 169) return 2;        // L
        if (cm <= 175) return 3;        // XL
        return 4;                       // XXL
    }

    // =========================================================================
    // 3. TRÍCH XUẤT CHIỀU CAO, CÂN NẶNG, GIỚI TÍNH, DÁNG NGƯỜI, NGỮ CẢNH
    // =========================================================================

    public Integer extractHeightCm(String norm) {
        if (norm == null || norm.isBlank()) return null;

        Matcher m1 = HEIGHT_M_PATTERN.matcher(norm);
        if (m1.find()) {
            return parseCentimetersAfterOneMeter(m1.group(1));
        }
        Matcher m2 = HEIGHT_DECIMAL_M_PATTERN.matcher(norm);
        if (m2.find()) {
            return parseCentimetersAfterOneMeter(m2.group(1));
        }
        Matcher m3 = HEIGHT_CM_PATTERN.matcher(norm);
        if (m3.find()) {
            return validateHeight(Integer.parseInt(m3.group(1)));
        }
        Matcher m4 = HEIGHT_KEYWORD_PATTERN.matcher(norm);
        if (m4.find()) {
            return validateHeight(Integer.parseInt(m4.group(1)));
        }
        return null;
    }

    private Integer parseCentimetersAfterOneMeter(String digits) {
        if (digits == null || digits.isEmpty()) return null;
        int sub = Integer.parseInt(digits);
        if (digits.length() == 1) {
            sub = sub * 10; // 1m6 -> 160, 1m7 -> 170
        }
        return validateHeight(100 + sub);
    }

    private Integer validateHeight(int cm) {
        return (cm >= 130 && cm <= 210) ? cm : null;
    }

    public Integer extractWeightKg(String norm) {
        if (norm == null || norm.isBlank()) return null;

        Matcher m1 = WEIGHT_UNIT_PATTERN.matcher(norm);
        if (m1.find()) {
            return validateWeight(Integer.parseInt(m1.group(1)));
        }
        Matcher m2 = WEIGHT_KEYWORD_PATTERN.matcher(norm);
        if (m2.find()) {
            return validateWeight(Integer.parseInt(m2.group(1)));
        }
        return null;
    }

    private Integer validateWeight(int kg) {
        return (kg >= 30 && kg <= 150) ? kg : null;
    }

    /**
     * Nhận diện giới tính an toàn: tránh nhầm "nấm lùn" ("nam lun") hay "năm nay" ("nam nay") thành giới tính Nam.
     */
    public Gender extractGender(String rawMessage, String norm) {
        if (norm == null || norm.isBlank()) return null;
        String rawLower = (rawMessage == null ? "" : rawMessage).toLowerCase(Locale.ROOT);

        // Nếu nhắc rõ "nam nữ" hoặc "unisex" -> không ép giới tính đơn
        if (norm.contains("unisex") || norm.contains("nam nu") || norm.contains("ca nam va nu") || norm.contains("cap doi")) {
            return null;
        }

        boolean explicitFemale = rawLower.contains("nữ")
                || norm.contains("con gai") || norm.contains("ban gai") || norm.contains("phu nu")
                || norm.contains("chi em") || norm.contains("nguoi yeu nu")
                || norm.matches(".*\\b(?:tang|cho)\\s+(?:me|vo)\\b.*")
                || norm.matches(".*\\bnu\\b.*");

        // Loại bỏ các cụm tiếng Việt dễ trùng chữ "nam" khi bỏ dấu ("nấm lùn", "năm nay", "năm mới", "năm trăm"...)
        String preCleanedRaw = rawLower.replaceAll("\\b(?:nấm|năm|nằm)\\b", " ");
        String cleanedForMale = stripAccents(preCleanedRaw)
                .replaceAll("\\bnam\\s+(?:lun|nay|ngoai|moi|sau|truoc|muoi|tram|nghin|ngan|tuoi|thang|ngay)\\b", " ");
        boolean explicitMale = norm.contains("con trai") || norm.contains("ban trai")
                || norm.contains("dan ong") || norm.contains("anh em")
                || norm.matches(".*\\b(?:tang|cho)\\s+(?:bo|ba|chong)\\b.*")
                || cleanedForMale.matches(".*\\bnam\\b.*");

        if (explicitFemale && !explicitMale) return Gender.FEMALE;
        if (explicitMale && !explicitFemale) return Gender.MALE;

        // Suy luận nhẹ nếu khách nhắc rõ đồ nữ đặc thù (đầm, chân váy)
        if (!explicitMale && (norm.contains("dam ") || norm.endsWith("dam") || norm.contains("chan vay") || norm.contains("vay "))) {
            return Gender.FEMALE;
        }
        return null;
    }

    public FitPreference extractFitPreference(String norm) {
        if (norm == null) return FitPreference.REGULAR;
        if (norm.contains("oversize") || norm.contains("form rong") || norm.contains("rong rai")
                || norm.contains("thoai mai") || norm.contains("mac rong") || norm.contains("thung")) {
            return FitPreference.RELAXED;
        }
        if (norm.contains("mac om") || norm.contains("form om") || norm.contains("om body")
                || norm.contains("gon dang") || norm.contains("slim")) {
            return FitPreference.SLIM;
        }
        return FitPreference.REGULAR;
    }

    public BodyShape extractBodyShape(String norm) {
        if (norm == null) return BodyShape.NONE;
        if (norm.contains("beo") || norm.contains("map") || norm.contains("mum mim")
                || norm.contains("tron tria") || norm.contains("che bung") || norm.contains("bung to")
                || norm.contains("bap tay to") || norm.contains("dui to") || norm.contains("big size")) {
            return BodyShape.CURVY;
        }
        if (norm.contains("nam lun") || norm.contains("thap") || norm.contains("nho con")
                || norm.contains("hack dang") || norm.contains("hack chieu cao") || norm.contains("keo dai chan")) {
            return BodyShape.PETITE;
        }
        if (norm.contains("gay") || norm.contains("om yeu") || norm.contains("manh khanh")
                || norm.contains("cao gay") || norm.contains("co huong")) {
            return BodyShape.SLIM_TALL;
        }
        return BodyShape.NONE;
    }

    public FashionContext extractFashionContext(String norm, BodyShape shape) {
        if (norm == null || norm.isBlank()) return FashionContext.NONE;

        if (norm.contains("phoi do") || norm.contains("phoi voi") || norm.contains("phoi cung")
                || norm.contains("mac voi") || norm.contains("mac cung") || norm.contains("mix do")
                || norm.contains("ket hop voi") || norm.contains("phoi sao")
                || norm.contains("phoi ao") || norm.contains("phoi quan") || norm.contains("phoi chan vay")
                || norm.contains("phoi khoac") || norm.contains("phoi blazer")) {
            return FashionContext.STYLING_MATCH;
        }
        if (norm.contains("tang qua") || norm.contains("mua tang") || norm.contains("qua sinh nhat")
                || norm.contains("sinh nhat") || norm.contains("valentine") || norm.contains("8/3") || norm.contains("20/10")) {
            return FashionContext.GIFT;
        }
        if (norm.contains("tap gym") || norm.contains("the thao") || norm.contains("chay bo")
                || norm.contains("yoga") || norm.contains("cau long") || norm.contains("tap luyen") || norm.contains("van dong")) {
            return FashionContext.SPORT_GYM;
        }
        if (norm.contains("di tiec") || norm.contains("dam cuoi") || norm.contains("an cuoi")
                || norm.contains("hen ho") || norm.contains("da hoi") || norm.contains("su kien")
                || norm.contains("sang trong") || norm.contains("tiec toi") || norm.contains("di bar")) {
            return FashionContext.PARTY_DATE;
        }
        if (norm.contains("cong so") || norm.contains("di lam") || norm.contains("van phong")
                || norm.contains("phong van") || norm.contains("gap doi tac") || norm.contains("lich su")) {
            return FashionContext.OFFICE;
        }
        if (norm.contains("troi lanh") || norm.contains("mua dong") || norm.contains("da lat")
                || norm.contains("sapa") || norm.contains("giu am") || norm.contains("se lanh") || norm.contains("mua gio")) {
            return FashionContext.COLD_WEATHER;
        }
        if (norm.contains("di bien") || norm.contains("du lich") || norm.contains("mua he")
                || norm.contains("dao pho") || norm.contains("di choi") || norm.contains("cafe")
                || norm.contains("ca phe") || norm.contains("picnic") || norm.contains("cuoi tuan")) {
            return FashionContext.BEACH_TRAVEL;
        }
        if (norm.contains("di hoc") || norm.contains("hang ngay") || norm.contains("nang dong")
                || norm.contains("streetwear") || norm.contains("ca tinh") || norm.contains("tre trung")) {
            return FashionContext.SCHOOL_DAILY;
        }
        if (shape != BodyShape.NONE) {
            return FashionContext.BODY_FLATTER;
        }
        return FashionContext.NONE;
    }

    private StylingTarget extractStylingTarget(String norm) {
        // Ưu tiên bắt đúng món khách đang HỎI TÌM để phối cùng (VD: "phối với quần nào", "mặc cùng áo gì", "khoác gì")
        if (Pattern.compile("(?:phoi|mac|ket hop|mix)\\s+(?:voi\\s+|cung\\s+)?(?:ao khoac|khoac|blazer|cardigan)|\\b(?:ao khoac|khoac|blazer|cardigan)\\s+(?:nao|gi)\\b").matcher(norm).find()) {
            return StylingTarget.OUTERWEAR;
        }
        if (Pattern.compile("(?:phoi|mac|ket hop|mix)\\s+(?:voi\\s+|cung\\s+)?(?:quan|chan vay)|\\b(?:quan|chan vay)\\s+(?:nao|gi)\\b").matcher(norm).find()) {
            return StylingTarget.BOTTOM;
        }
        if (Pattern.compile("(?:phoi|mac|ket hop|mix)\\s+(?:voi\\s+|cung\\s+)?(?:ao|so mi|thun|polo)|\\b(?:ao|so mi|thun|polo)\\s+(?:nao|gi)\\b").matcher(norm).find()) {
            return StylingTarget.TOP;
        }

        boolean mentionsBottom = norm.contains("quan") || norm.contains("chan vay");
        boolean mentionsTop = norm.contains("ao ") || norm.endsWith("ao") || norm.contains("so mi") || norm.contains("thun") || norm.contains("polo");
        boolean mentionsDress = norm.contains("dam") || norm.contains("vay lien");

        if (mentionsBottom && !mentionsTop) {
            return StylingTarget.TOP;
        }
        if (mentionsTop && !mentionsBottom) {
            return StylingTarget.BOTTOM;
        }
        if (mentionsDress) {
            return StylingTarget.OUTERWEAR;
        }
        return StylingTarget.ANY;
    }

    public boolean matchesStylingTarget(ProductDetailDto p, StylingTarget target) {
        if (p == null || target == null || target == StylingTarget.ANY) return true;
        String cat = stripAccents(p.categoryName());
        String name = stripAccents(p.name());
        String text = cat + " " + name;
        return switch (target) {
            case BOTTOM -> containsAny(text, "quan", "chan vay", "culottes", "jogger", "short", "jean");
            case TOP -> containsAny(text, "ao", "so mi", "thun", "polo", "len", "hoodie", "khoac", "blazer")
                    && !containsAny(cat, "quan", "chan vay", "dam");
            case OUTERWEAR -> containsAny(text, "khoac", "blazer", "cardigan", "trench", "hoodie");
            case ANY -> true;
        };
    }

    private boolean isBodySizeFollowUp(String norm) {
        return norm.contains("mac size gi") || norm.contains("size nao vua") || norm.contains("chon size")
                || norm.contains("tu van size") || norm.contains("vua size nao") || norm.contains("mac vua khong")
                || norm.contains("vua khong");
    }

    private boolean isFollowUpMessage(String norm) {
        return norm.length() <= 35 || norm.contains("mau nao khac") || norm.contains("con mau nao")
                || norm.contains("re hon") || norm.contains("mau tren") || norm.contains("cai tren")
                || norm.contains("tu van them");
    }

    // =========================================================================
    // 4. LỌC & CHẤM ĐIỂM SẢN PHẨM THỰC TẾ TRONG KHO
    // =========================================================================

    public boolean matchesGender(ProductDetailDto p, Gender targetGender) {
        if (targetGender == null || p == null || p.gender() == null) return true;
        return p.gender() == targetGender || p.gender() == Gender.UNISEX;
    }

    public boolean hasRecommendedSizeInStock(ProductDetailDto p, SizeAdvice advice) {
        if (p == null || advice == null || advice.recommendedSizes().isEmpty()) return true;
        if (p.soldOut() || p.totalStock() <= 0) return false;

        Set<String> targets = new LinkedHashSet<>();
        for (String s : advice.recommendedSizes()) {
            String u = s.toUpperCase(Locale.ROOT);
            targets.add(u);
            if ("XXL".equals(u)) targets.add("2XL");
            if ("2XL".equals(u)) targets.add("XXL");
        }

        if (p.variants() != null && !p.variants().isEmpty()) {
            for (VariantDto v : p.variants()) {
                if (v.stockQuantity() <= 0 || v.size() == null) continue;
                String vSize = v.size().trim().toUpperCase(Locale.ROOT);
                if (targets.contains(vSize) || vSize.contains("FREE")) {
                    return true;
                }
            }
            return false;
        }

        if (p.sizes() != null) {
            for (String s : p.sizes()) {
                String u = s.trim().toUpperCase(Locale.ROOT);
                if (targets.contains(u) || u.contains("FREE")) return true;
            }
        }
        return false;
    }

    /**
     * Liệt kê các biến thể còn hàng đúng với size gợi ý của 1 sản phẩm cụ thể.
     */
    public List<VariantDto> matchingInStockVariants(ProductDetailDto p, SizeAdvice advice) {
        if (p == null || p.variants() == null || advice == null) return List.of();
        Set<String> targets = new LinkedHashSet<>();
        for (String s : advice.recommendedSizes()) {
            String u = s.toUpperCase(Locale.ROOT);
            targets.add(u);
            if ("XXL".equals(u)) targets.add("2XL");
            if ("2XL".equals(u)) targets.add("XXL");
        }
        return p.variants().stream()
                .filter(v -> v.stockQuantity() > 0 && v.size() != null)
                .filter(v -> {
                    String vs = v.size().trim().toUpperCase(Locale.ROOT);
                    return targets.contains(vs) || vs.contains("FREE");
                })
                .toList();
    }

    /**
     * Sắp xếp & lọc danh sách sản phẩm phù hợp nhất theo: Giới tính + Tồn kho đúng Size + Ngữ cảnh + Từ khóa câu hỏi.
     */
    public List<ProductDetailDto> rankAndFilterProducts(List<ProductDetailDto> candidates,
                                                        String question,
                                                        AnalyzedContext ctx,
                                                        int limit) {
        if (candidates == null || candidates.isEmpty()) return List.of();

        String normQ = stripAccents(question == null ? "" : question);
        String[] words = normQ.replaceAll("[^a-z0-9\\s]", " ").split("\\s+");

        // 1. Lọc cứng theo giới tính nếu khách có nói rõ (nhưng luôn cho phép UNISEX)
        List<ProductDetailDto> pool = candidates;
        if (ctx != null && ctx.gender() != null) {
            List<ProductDetailDto> genderFiltered = candidates.stream()
                    .filter(p -> matchesGender(p, ctx.gender()))
                    .toList();
            if (!genderFiltered.isEmpty()) {
                pool = genderFiltered;
            }
        }

        // 2. Ưu tiên sản phẩm còn hàng (trừ khi tất cả đều hết hàng)
        List<ProductDetailDto> inStockPool = pool.stream()
                .filter(p -> !p.soldOut() && p.totalStock() > 0)
                .toList();
        if (!inStockPool.isEmpty()) {
            pool = inStockPool;
        }

        // 3. Nếu đang hỏi phối đồ (VD: "áo sơ mi phối với quần nào?") -> lọc cứng đúng món cần phối (QUẦN / ÁO / ÁO KHOÁC)
        if (ctx != null && ctx.fashionContext() == FashionContext.STYLING_MATCH && ctx.stylingTarget() != StylingTarget.ANY) {
            List<ProductDetailDto> targetMatched = pool.stream()
                    .filter(p -> matchesStylingTarget(p, ctx.stylingTarget()))
                    .toList();
            if (!targetMatched.isEmpty()) {
                pool = targetMatched;
            }
        }

        // 4. Nếu có SizeAdvice -> ưu tiên mạnh các mẫu còn tồn kho đúng size gợi ý
        if (ctx != null && ctx.hasSizeAdvice()) {
            List<ProductDetailDto> sizeMatched = pool.stream()
                    .filter(p -> hasRecommendedSizeInStock(p, ctx.sizeAdvice()))
                    .toList();
            if (!sizeMatched.isEmpty()) {
                pool = sizeMatched;
            }
        }

        // 5. Chấm điểm tổng hợp theo ngữ cảnh + khớp từ khóa + độ ưu tiên giới tính chính xác
        List<ProductDetailDto> ranked = pool.stream()
                .sorted(Comparator.comparingInt((ProductDetailDto p) -> -scoreProduct(p, words, ctx)))
                .limit(limit)
                .toList();

        return ranked;
    }

    private int scoreProduct(ProductDetailDto p, String[] queryWords, AnalyzedContext ctx) {
        String name = stripAccents(p.name());
        String cat = stripAccents(p.categoryName());
        String desc = stripAccents(p.description());
        String full = name + " " + cat + " " + desc;

        int score = 0;

        // Ưu tiên khớp đúng giới tính chính xác hơn UNISEX một chút (VD: nữ -> đầm/đồ nữ trước, rồi mới tới unisex)
        if (ctx != null && ctx.gender() != null) {
            if (p.gender() == ctx.gender()) score += 25;
            else if (p.gender() == Gender.UNISEX) score += 10;
        }

        // Ưu tiên có đúng primarySize còn hàng
        if (ctx != null && ctx.hasSizeAdvice() && p.variants() != null) {
            String primary = ctx.sizeAdvice().primarySize();
            boolean hasPrimary = p.variants().stream()
                    .anyMatch(v -> v.stockQuantity() > 0 && v.size() != null && v.size().trim().equalsIgnoreCase(primary));
            if (hasPrimary) score += 30;
            else if (hasRecommendedSizeInStock(p, ctx.sizeAdvice())) score += 18;
        }

        // Chấm điểm ngữ cảnh thời trang
        if (ctx != null && ctx.fashionContext() != FashionContext.NONE) {
            score += scoreForFashionContext(full, name, cat, ctx.fashionContext(), ctx.stylingTarget(), ctx.bodyShape());
        }

        // Chấm điểm từ khóa trực tiếp trong câu hỏi
        for (String w : queryWords) {
            if (w.length() < 2 || isStopWord(w)) continue;
            if (name.contains(w) || cat.contains(w)) score += 12;
            else if (desc.contains(w)) score += 5;
        }

        // Sản phẩm đang sale được ưu tiên nhẹ nếu cùng điểm
        if (p.onSale()) score += 2;

        return score;
    }

    private int scoreForFashionContext(String full, String name, String cat,
                                       FashionContext fc, StylingTarget target, BodyShape shape) {
        return switch (fc) {
            case OFFICE -> containsAny(full, "so mi", "quan tay", "blazer", "cong so", "chan vay", "vest", "dam") ? 35 : 0;
            case PARTY_DATE -> containsAny(full, "dam", "lua", "hoa nhi", "midi", "blazer", "so mi", "da hoi", "sang") ? 35 : 0;
            case BEACH_TRAVEL -> containsAny(full, "hoa nhi", "linen", "short", "culottes", "dam", "cotton", "polo", "thun") ? 35 : 0;
            case SCHOOL_DAILY -> containsAny(full, "ao thun", "oversize", "jean", "jogger", "kaki", "hoodie", "basic", "polo") ? 35 : 0;
            case SPORT_GYM -> containsAny(full, "gym", "the thao", "dry-fit", "dryfit", "co gian", "jogger", "short", "thun") ? 40 : 0;
            case COLD_WEATHER -> containsAny(full, "khoac", "hoodie", "ni", "len", "blazer", "denim", "cardigan", "trench") ? 40 : 0;
            case GIFT -> containsAny(full, "so mi", "dam", "ao thun", "khoac", "polo", "basic", "lua") ? 20 : 0;
            case STYLING_MATCH -> switch (target) {
                case TOP -> containsAny(cat + " " + name, "ao", "so mi", "thun", "polo", "len", "khoac", "hoodie") ? 40 : 0;
                case BOTTOM -> containsAny(cat + " " + name, "quan", "chan vay", "culottes", "jean", "short", "jogger") ? 40 : 0;
                case OUTERWEAR -> containsAny(cat + " " + name, "khoac", "blazer", "cardigan", "denim", "trench") ? 40 : 0;
                case ANY -> 10;
            };
            case BODY_FLATTER -> switch (shape) {
                case CURVY -> containsAny(full, "oversize", "suong", "ong rong", "culottes", "den", "toi mau", "a-line", "midi") ? 35 : 0;
                case PETITE -> containsAny(full, "dang ngan", "cap cao", "short", "chan vay", "midi", "croptop", "slim") ? 35 : 0;
                case SLIM_TALL -> containsAny(full, "oversize", "linen", "blazer", "len", "hoodie", "ong rong", "be", "trang") ? 35 : 0;
                case NONE -> 0;
            };
            case NONE -> 0;
        };
    }

    // =========================================================================
    // 5. DỰNG KHỐI NGỮ CẢNH ĐƯA VÀO PROMPT GEMINI AI
    // =========================================================================

    public String buildPromptGuidance(AnalyzedContext ctx) {
        if (ctx == null) return "";
        StringBuilder sb = new StringBuilder();

        if (ctx.hasSizeAdvice()) {
            SizeAdvice sa = ctx.sizeAdvice();
            sb.append("=== PHÂN TÍCH SỐ ĐO & TƯ VẤN SIZE (TỪ BẢNG SIZE CHUẨN FASHIONSHOP) ===\n");
            sb.append("• Nhận định: ").append(sa.explanation()).append("\n");
            sb.append("• Size đề xuất: ").append(sa.sizeListText()).append("\n");
            if (sa.missingWeight() || sa.missingGender()) {
                sb.append("• LƯU Ý: Hãy tư vấn tự nhiên theo các sản phẩm còn sẵn size ").append(sa.sizeListText())
                        .append(" bên dưới, và ở câu hỏi cuối hãy khéo léo hỏi thêm ");
                List<String> missing = new ArrayList<>();
                if (sa.missingWeight()) missing.add("cân nặng (kg)");
                if (sa.missingGender()) missing.add("giới tính (đồ Nam hay Nữ)");
                sb.append(String.join(" và ", missing)).append(" để chốt chuẩn xác 1 size nhất.\n");
            } else {
                sb.append("• LƯU Ý: Hãy giải thích rõ vì sao chọn Size ").append(sa.primarySize())
                        .append(" và ưu tiên giới thiệu các mẫu đang còn hàng size đó bên dưới.\n");
            }
            sb.append("\n");
        }

        if (ctx.gender() != null || ctx.fashionContext() != FashionContext.NONE || ctx.bodyShape() != BodyShape.NONE) {
            sb.append("=== NGỮ CẢNH & NHU CẦU KHÁCH HÀNG ===\n");
            if (ctx.gender() != null) {
                sb.append("• Đối tượng: ").append(ctx.gender() == Gender.FEMALE ? "Thời trang Nữ (hoặc Unisex)" : "Thời trang Nam (hoặc Unisex)").append("\n");
            }
            if (ctx.fashionContext() != FashionContext.NONE) {
                sb.append("• Dịp / Ngữ cảnh: ").append(ctx.fashionContext().displayName())
                        .append(" — ").append(ctx.fashionContext().advisorGuidance()).append("\n");
                if (ctx.fashionContext() == FashionContext.STYLING_MATCH && ctx.stylingTarget() != StylingTarget.ANY) {
                    String targetNote = switch (ctx.stylingTarget()) {
                        case BOTTOM -> "Khách đang hỏi tìm QUẦN / CHÂN VÁY để phối cùng áo. CHỈ giới thiệu các mẫu QUẦN / CHÂN VÁY bên dưới, KHÔNG giới thiệu lại áo.";
                        case TOP -> "Khách đang hỏi tìm ÁO để phối cùng quần/váy. CHỈ giới thiệu các mẫu ÁO bên dưới, KHÔNG giới thiệu lại quần.";
                        case OUTERWEAR -> "Khách đang hỏi tìm ÁO KHOÁC / BLAZER để khoác ngoài. CHỈ giới thiệu các mẫu áo khoác bên dưới.";
                        case ANY -> "";
                    };
                    if (!targetNote.isEmpty()) {
                        sb.append("• MỤC TIÊU PHỐI ĐỒ (BẮT BUỘC): ").append(targetNote).append("\n");
                    }
                }
            }
            if (ctx.bodyShape() != BodyShape.NONE) {
                sb.append("• Dáng người cần lưu ý: ").append(bodyShapeGuidance(ctx.bodyShape())).append("\n");
            }
            if (ctx.fitPreference() != FitPreference.REGULAR) {
                sb.append("• Sở thích mặc: ").append(ctx.fitPreference() == FitPreference.RELAXED ? "Thích mặc rộng rãi, thoải mái / oversize" : "Thích mặc ôm gọn dáng").append("\n");
            }
            sb.append("\n");
        }

        return sb.toString();
    }

    public String formatConversationHistory(List<ChatTurn> history) {
        if (history == null || history.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("=== LỊCH SỬ HỘI THOẠI GẦN ĐÂY (HÃY NHỚ NGỮ CẢNH NÀY) ===\n");
        int start = Math.max(0, history.size() - 6);
        for (int i = start; i < history.size(); i++) {
            ChatTurn t = history.get(i);
            if (t == null || t.content() == null || t.content().isBlank()) continue;
            String label = "user".equalsIgnoreCase(t.role()) ? "Khách" : "FashionShop";
            String content = t.content().trim();
            if (content.length() > 350) content = content.substring(0, 350) + "...";
            sb.append(label).append(": ").append(content).append("\n");
        }
        sb.append("\n");
        return sb.toString();
    }

    private String bodyShapeGuidance(BodyShape shape) {
        return switch (shape) {
            case CURVY -> "Khách muốn che khuyết điểm / gọn dáng -> khuyên chọn tông màu tối/trung tính, dáng suông, cạp cao hoặc oversize nhẹ.";
            case PETITE -> "Khách có chiều cao khiêm tốn muốn hack dáng -> khuyên chọn quần/váy cạp cao, áo dáng ngắn gọn gàng, tránh đồ quá dài rộng nuốt dáng.";
            case SLIM_TALL -> "Khách dáng gầy/mảnh -> khuyên chọn tông màu sáng/pastel, chất vải đứng form hoặc layering (khoác ngoài) giúp đầy đặn hơn.";
            case NONE -> "";
        };
    }

    public static String formatHeight(int cm) {
        return "1m" + String.format("%02d", cm - 100);
    }

    private static boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) return true;
        }
        return false;
    }

    private static boolean isStopWord(String w) {
        return Set.of("toi", "minh", "ban", "cho", "xin", "hoi", "tu", "van", "giup", "voi",
                "cua", "nay", "kia", "nao", "nhung", "cac", "mot", "mac", "dep", "hop", "phu",
                "khong", "duoc", "nha", "nhe", "shop", "cao", "nang", "size", "can", "muon").contains(w);
    }

    static String stripAccents(String s) {
        return Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replace('đ', 'd').replace('Đ', 'D')
                .toLowerCase(Locale.ROOT);
    }
}
