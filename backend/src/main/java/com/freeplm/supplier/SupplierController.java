package com.freeplm.supplier;

import com.freeplm.access.CurrentUser;
import com.freeplm.common.PageQuery;
import com.freeplm.common.PageResult;
import com.freeplm.supplier.CompanyMapper.Company;
import com.freeplm.supplier.CompanyMapper.CompanyFilter;
import com.freeplm.supplier.CompanyMapper.CompanyPart;
import com.freeplm.supplier.CompanyService.CompanyContent;
import com.freeplm.supplier.ManufacturerPartMapper.QuoteContent;
import com.freeplm.supplier.ManufacturerPartService.PartMpns;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 廠商、製造商料號與報價。檢視開放給所有登入者。 */
@RestController
@RequestMapping("/api")
class SupplierController {

    private static final String MANAGE = "hasAuthority('supplier.manage')";
    private static final String APPROVE = "hasAuthority('manufacturer_part.approve')";

    record CreateCompany(
            @NotBlank @Pattern(regexp = "\\s*[A-Za-z0-9][A-Za-z0-9._-]{0,19}\\s*",
                    message = "代碼為 1～20 個英數字、點、底線或連字號，並以英數字開頭") String code,
            @NotBlank @Size(max = 200) String name, @NotNull Boolean manufacturer, @NotNull Boolean supplier,
            @Size(max = 2000) String contact) {
    }

    record UpdateCompany(@NotBlank @Size(max = 200) String name, @NotNull Boolean manufacturer, @NotNull Boolean supplier,
            @Size(max = 2000) String contact, @NotNull Boolean active, @NotNull Integer version) {
    }

    record AddMpn(@NotNull Long manufacturerId,
            @NotBlank @Size(max = 100) @Pattern(regexp = MPN, message = MPN_MESSAGE) String mpn,
            @Min(1) @Max(999) Integer priority) {
    }

    record UpdateMpn(@NotNull Long manufacturerId,
            @NotBlank @Size(max = 100) @Pattern(regexp = MPN, message = MPN_MESSAGE) String mpn,
            @NotNull @Min(1) @Max(999) Integer priority, @NotNull Integer version) {
    }

    record ChangeStatus(@NotNull MpnStatus status, @NotBlank @Size(max = 500) String reason, @NotNull Integer version) {
    }

    /** version 只在修改時需要。 */
    record SaveQuote(@NotNull Long supplierId,
            @NotNull @DecimalMin("0") @Digits(integer = 12, fraction = 6, message = "單價最多 12 位整數與 6 位小數") BigDecimal unitPrice,
            @NotBlank @Pattern(regexp = "[A-Z]{3}", message = "幣別為 3 個大寫英文字母，例如 TWD") String currency,
            @NotNull @DecimalMin(value = "0", inclusive = false, message = "最小訂購量必須大於 0")
            @Digits(integer = 12, fraction = 6, message = "最小訂購量最多 12 位整數與 6 位小數") BigDecimal minOrderQty,
            @NotNull @Min(0) @Max(9999) Integer leadTimeDays, @NotNull LocalDate validFrom, LocalDate validTo, Integer version) {

        QuoteContent content() {
            return new QuoteContent(supplierId, unitPrice, currency, minOrderQty, leadTimeDays, validFrom, validTo);
        }
    }

    /** 只有空白與連字號時，比對用的內容會是空的。 */
    private static final String MPN = "(?s).*[\\p{L}\\p{N}].*";
    private static final String MPN_MESSAGE = "製造商料號必須包含英數字";

    private final CompanyService companies;
    private final ManufacturerPartService mpns;

    SupplierController(CompanyService companies, ManufacturerPartService mpns) {
        this.companies = companies;
        this.mpns = mpns;
    }

    @GetMapping("/companies")
    PageResult<Company> companies(CompanyFilter filter, @Valid PageQuery page) {
        return companies.find(filter, page);
    }

    @GetMapping("/companies/{id}")
    Company company(@PathVariable long id) {
        return companies.get(id);
    }

    /** 這家廠商製造或報價的零件。 */
    @GetMapping("/companies/{id}/parts")
    PageResult<CompanyPart> companyParts(@PathVariable long id, @Valid PageQuery page) {
        return companies.parts(id, page);
    }

    @PostMapping("/companies")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(MANAGE)
    Company create(@Valid @RequestBody CreateCompany r, @AuthenticationPrincipal CurrentUser me) {
        return companies.create(r.code(), new CompanyContent(r.name(), r.manufacturer(), r.supplier(), r.contact()), me.id());
    }

    @PutMapping("/companies/{id}")
    @PreAuthorize(MANAGE)
    Company update(@PathVariable long id, @Valid @RequestBody UpdateCompany r, @AuthenticationPrincipal CurrentUser me) {
        return companies.update(id, new CompanyContent(r.name(), r.manufacturer(), r.supplier(), r.contact()), r.active(),
                r.version(), me.id());
    }

    @GetMapping("/parts/{partId}/manufacturer-parts")
    PartMpns mpns(@PathVariable long partId, @AuthenticationPrincipal CurrentUser me) {
        return mpns.get(partId, me);
    }

    @PostMapping("/parts/{partId}/manufacturer-parts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(MANAGE)
    PartMpns addMpn(@PathVariable long partId, @Valid @RequestBody AddMpn r, @AuthenticationPrincipal CurrentUser me) {
        return mpns.add(partId, r.manufacturerId(), r.mpn(), r.priority(), me);
    }

    @PutMapping("/manufacturer-parts/{id}")
    @PreAuthorize(MANAGE)
    PartMpns updateMpn(@PathVariable long id, @Valid @RequestBody UpdateMpn r, @AuthenticationPrincipal CurrentUser me) {
        return mpns.update(id, r.manufacturerId(), r.mpn(), r.priority(), r.version(), me);
    }

    @DeleteMapping("/manufacturer-parts/{id}")
    @PreAuthorize(MANAGE)
    PartMpns deleteMpn(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        return mpns.delete(id, version, me);
    }

    @PutMapping("/manufacturer-parts/{id}/status")
    @PreAuthorize(APPROVE)
    PartMpns changeStatus(@PathVariable long id, @Valid @RequestBody ChangeStatus r, @AuthenticationPrincipal CurrentUser me) {
        return mpns.changeStatus(id, r.status(), r.reason(), r.version(), me);
    }

    @PostMapping("/manufacturer-parts/{id}/quotes")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(MANAGE)
    PartMpns addQuote(@PathVariable long id, @Valid @RequestBody SaveQuote r, @AuthenticationPrincipal CurrentUser me) {
        return mpns.addQuote(id, r.content(), me);
    }

    @PutMapping("/supplier-quotes/{id}")
    @PreAuthorize(MANAGE)
    PartMpns updateQuote(@PathVariable long id, @Valid @RequestBody SaveQuote r, @AuthenticationPrincipal CurrentUser me) {
        return mpns.updateQuote(id, r.content(), r.version() == null ? 0 : r.version(), me);
    }

    @DeleteMapping("/supplier-quotes/{id}")
    @PreAuthorize(MANAGE)
    PartMpns deleteQuote(@PathVariable long id, @RequestParam int version, @AuthenticationPrincipal CurrentUser me) {
        return mpns.deleteQuote(id, version, me);
    }
}
