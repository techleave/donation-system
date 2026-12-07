package org.hkvc.donate;

import static org.hkvc.donate.Application.*;

import java.util.*;

/** Fixed campaign requirements, independently enforced on the server. */
final class LeafRules {
  static final String CATEGORY = "gift66e7d1f75cda4ddd93ef092ecfa59178";

  static boolean isLeaf(String category) {
    return CATEGORY.equals(category);
  }

  static int validate(
      Map<String, Object> submitted, Map<String, Object> fields, String donorId, Store store)
      throws Exception {
    String mode = string(submitted, "leafMode"), name = string(submitted, "leafName").trim();
    Validation.require(
        List.of("zh", "en", "logo").contains(mode),
        "請選擇中文、英文或 Logo / Choose Chinese, English or Logo");
    if (mode.equals("logo")) {
      String key = string(submitted, "leafLogo");
      Validation.require(
          key.matches("[0-9a-f-]{36}\\.(png|jpg)")
              && java.nio.file.Files.isRegularFile(
                  store.object("leaf-logos/" + donorId + "/" + key)),
          "請上傳 PNG 或 JPG Logo / Upload a PNG or JPG logo");
      fields.put(
          "leafLogo",
          field("Logo 檔案", "Logo file", "/api/leaf-logo?donorId=" + donorId + "&key=" + key));
    } else {
      int count = name.codePointCount(0, name.length()), max = mode.equals("zh") ? 14 : 38;
      Validation.require(count >= 1 && count <= max, "姓名超出字數限制 / Name exceeds the character limit");
      boolean valid =
          mode.equals("en")
              ? name.matches("[\\x20-\\x7E]+") && name.matches(".*[A-Za-z].*")
              : name.matches("[\\p{IsHan}\\p{P}0-9 ]+")
                  && name.codePoints()
                      .anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
      Validation.require(
          valid,
          mode.equals("en")
              ? "只可輸入英文、數字、空格及標點（最多 38 字元） / English letters, numbers, spaces and punctuation only"
                  + " (max 38 characters)"
              : "只可輸入中文、數字、空格及標點（最多 14 字） / Chinese, numbers, spaces and punctuation only (max 14"
                  + " characters)");
      fields.put("leafName", field("紀念葉展示姓名", "Name displayed on the leaf", name));
    }
    fields.put(
        "leafMode",
        field(
            "展示內容",
            "Personalisation",
            map(
                "zh",
                mode.equals("zh") ? "中文姓名" : mode.equals("en") ? "英文姓名" : "Logo",
                "en",
                mode.equals("zh") ? "Chinese name" : mode.equals("en") ? "English name" : "Logo")));
    fields.put(
        "leafArrangement",
        field(
            "紀念葉製作安排",
            "Leaf arrangements",
            map(
                "zh",
                "管理員將親自聯絡，確認紀念葉大小及製作安排。",
                "en",
                "Our administrator will contact you personally to confirm leaf size and production"
                    + " arrangements.")));
    return 1;
  }
}
