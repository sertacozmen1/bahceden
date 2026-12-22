import { fireEvent, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithIntl } from "@/test/intl";
import type { SellerListingView } from "@/features/listings/api";
import { ListingForm } from "./ListingForm";

/**
 * İlan bilgileri formu (product-listings spec'i "Onaylı satıcı ilan oluşturur
 * ve düzenler"). Ağ ve yönlendirici taklit edilir (AGENTS.md §12.6).
 */

const router = { push: vi.fn(), refresh: vi.fn() };

vi.mock("next/navigation", () => ({ useRouter: () => router }));

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const listing: SellerListingView = {
  id: 7,
  slug: "salkim-domates",
  name: "Salkım Domates",
  description: "Tarla domatesi.",
  unit: "KILOGRAM",
  unitPrice: { amount: 2450, currency: "TRY" },
  stockQuantity: 80,
  dispatchDays: 3,
  status: "DRAFT",
  updatedAt: "2026-10-08T09:30:00Z",
  photos: [],
};

function fill(name: string, price: string, stock: string) {
  fireEvent.change(screen.getByLabelText("Ürün adı"), { target: { value: name } });
  fireEvent.change(screen.getByLabelText("Birim fiyat (TL)"), { target: { value: price } });
  fireEvent.change(screen.getByLabelText("Stok miktarı"), { target: { value: stock } });
}

beforeEach(() => {
  router.push.mockReset();
  router.refresh.mockReset();
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("ListingForm", () => {
  it("geçersiz fiyat ve stoku göndermeden işaretler", async () => {
    const fetchMock = vi.fn();
    vi.stubGlobal("fetch", fetchMock);
    renderWithIntl(<ListingForm mode="create" />);

    fill("Domates", "yirmi", "-3");
    fireEvent.click(screen.getByRole("button", { name: "Taslak olarak kaydet" }));

    expect(await screen.findByText("Geçerli bir fiyat girin (örn. 24,50).")).toBeDefined();
    expect(screen.getByText("Stok için 0 veya daha büyük bir tam sayı girin.")).toBeDefined();
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it("taslağı fiyatı kuruşa çevirerek oluşturur ve düzenleme sayfasına gider", async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(201, listing));
    vi.stubGlobal("fetch", fetchMock);
    renderWithIntl(<ListingForm mode="create" />);

    fill("Salkım Domates", "24,50", "80");
    fireEvent.click(screen.getByRole("radio", { name: "Demet" }));
    fireEvent.click(screen.getByRole("radio", { name: "1 iş günü" }));
    fireEvent.click(screen.getByRole("button", { name: "Taslak olarak kaydet" }));

    await waitFor(() => expect(router.push).toHaveBeenCalledWith("/seller/products/7"));
    const [path, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(path).toBe("/api/seller/products");
    expect(JSON.parse(String(init.body))).toEqual({
      name: "Salkım Domates",
      description: "",
      unit: "BUNCH",
      priceAmount: 2450,
      stockQuantity: 80,
      dispatchDays: 1,
    });
  });

  it("sunucunun alan hatasını ilgili alana bağlar", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(
        jsonResponse(400, {
          code: "VALIDATION_FAILED",
          message: "Gönderilen değerler geçersiz.",
          fieldErrors: [{ field: "name", message: "İlan adı en az 2, en çok 200 karakter olmalıdır" }],
        }),
      ),
    );
    renderWithIntl(<ListingForm mode="create" />);

    fill("X", "10", "1");
    fireEvent.click(screen.getByRole("button", { name: "Taslak olarak kaydet" }));

    expect(await screen.findByText("İlan adı en az 2, en çok 200 karakter olmalıdır")).toBeDefined();
    expect(screen.getByLabelText("Ürün adı").getAttribute("aria-invalid")).toBe("true");
    expect(router.push).not.toHaveBeenCalled();
  });

  it("düzenlemede mevcut değerlerle gelir, PUT ile kaydeder ve sonucu bildirir", async () => {
    const fetchMock = vi.fn().mockResolvedValue(jsonResponse(200, listing));
    vi.stubGlobal("fetch", fetchMock);
    renderWithIntl(<ListingForm mode="edit" listing={listing} />);

    expect(screen.getByLabelText<HTMLInputElement>("Birim fiyat (TL)").value).toBe("24,50");
    expect(screen.getByLabelText<HTMLInputElement>("Stok miktarı").value).toBe("80");
    fireEvent.click(screen.getByRole("button", { name: "Değişiklikleri kaydet" }));

    expect(await screen.findByText("Değişiklikler kaydedildi.")).toBeDefined();
    const [path, init] = fetchMock.mock.calls[0] as [string, RequestInit];
    expect(path).toBe("/api/seller/products/7");
    expect(init.method).toBe("PUT");
    // Kayıtlı kargoya verme süresi (3) seçili gelir ve aynen gönderilir.
    expect(JSON.parse(String(init.body))).toMatchObject({ dispatchDays: 3 });
    expect(router.refresh).toHaveBeenCalled();
  });

  describe("düzenlemede stok (fix-listing-lost-updates D3)", () => {
    const stockBox = () => screen.getByLabelText<HTMLInputElement>("Stok miktarı");
    const save = () => fireEvent.click(screen.getByRole("button", { name: "Değişiklikleri kaydet" }));
    const sentBody = (fetchMock: ReturnType<typeof vi.fn>, call: number): unknown =>
      JSON.parse(String((fetchMock.mock.calls[call] as [string, RequestInit])[1].body));
    const soldTo = (stockQuantity: number, updatedAt: string): SellerListingView => ({
      ...listing,
      stockQuantity,
      updatedAt,
    });
    const stockChanged = () =>
      jsonResponse(409, {
        code: "PRODUCT_STOCK_CHANGED",
        message: "Stok bu arada değişti.",
        fieldErrors: [{ field: "stockQuantity", message: "Stok bu arada değişti." }],
      });

    it("dokunulmamış stoku gördüğü değerle gönderir; art arda iki kayıt satışı ezmez", async () => {
      const afterSale = soldTo(77, "2026-10-08T10:00:00Z");
      const fetchMock = vi.fn().mockImplementation(async () => jsonResponse(200, afterSale));
      vi.stubGlobal("fetch", fetchMock);
      renderWithIntl(<ListingForm mode="edit" listing={listing} />);

      save();
      expect(await screen.findByText("Değişiklikler kaydedildi.")).toBeDefined();
      expect(sentBody(fetchMock, 0)).toMatchObject({ stockQuantity: 80, expectedStockQuantity: 80 });
      // Sayfa yenilenmesi beklenmeden kutu sunucunun döndürdüğü stoku gösterir.
      expect(stockBox().value).toBe("77");

      save();
      await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
      expect(sentBody(fetchMock, 1)).toMatchObject({ stockQuantity: 77, expectedStockQuantity: 77 });
    });

    it("sayfa yenilenince dokunulmamış kutu güncellenir", () => {
      const { rerender } = renderWithIntl(<ListingForm mode="edit" listing={listing} />);

      rerender(<ListingForm mode="edit" listing={soldTo(77, "2026-10-08T10:00:00Z")} />);

      expect(stockBox().value).toBe("77");
    });

    it("yazılmış stok yenilemede korunur ve yazmaya başlarken görülen değerle gönderilir", async () => {
      const fetchMock = vi.fn().mockResolvedValue(stockChanged());
      vi.stubGlobal("fetch", fetchMock);
      const { rerender } = renderWithIntl(<ListingForm mode="edit" listing={listing} />);

      fireEvent.change(stockBox(), { target: { value: "100" } });
      rerender(<ListingForm mode="edit" listing={soldTo(77, "2026-10-08T10:00:00Z")} />);
      expect(stockBox().value).toBe("100");

      save();
      await waitFor(() => expect(fetchMock).toHaveBeenCalled());
      expect(sentBody(fetchMock, 0)).toMatchObject({ stockQuantity: 100, expectedStockQuantity: 80 });
    });

    it("çakışmada hatayı ve güncel stoku gösterir; yeniden kayıt güncel stoka dayanır", async () => {
      const fetchMock = vi
        .fn()
        .mockResolvedValueOnce(stockChanged())
        .mockResolvedValueOnce(jsonResponse(200, soldTo(100, "2026-10-08T11:00:00Z")));
      vi.stubGlobal("fetch", fetchMock);
      const { rerender } = renderWithIntl(<ListingForm mode="edit" listing={listing} />);

      fireEvent.change(stockBox(), { target: { value: "100" } });
      save();
      expect(await screen.findByText("Stok bu arada değişti.")).toBeDefined();
      expect(router.refresh).toHaveBeenCalled();
      rerender(<ListingForm mode="edit" listing={soldTo(77, "2026-10-08T10:00:00Z")} />);
      expect(screen.getByText("Şu anki stok: 77")).toBeDefined();
      expect(stockBox().value).toBe("100");

      save();
      expect(await screen.findByText("Değişiklikler kaydedildi.")).toBeDefined();
      expect(sentBody(fetchMock, 1)).toMatchObject({ stockQuantity: 100, expectedStockQuantity: 77 });
    });
  });
});
