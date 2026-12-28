import { describe, expect, it, vi } from "vitest";

/**
 * İlan güncelleme Route Handler'ı (ADR-023). Beklenen stok `api`'ye ulaşmazsa
 * aradaki satış sessizce ezilir (ADR-115); bu yüzden iletildiği sabitlenir.
 */

const updateListing = vi.fn();

vi.mock("@/features/listings/api", () => ({ updateListing }));
vi.mock("@/lib/session", () => ({ readAccessToken: async () => "test-erisim" }));
vi.mock("next-intl/server", () => ({ getTranslations: async () => (key: string) => key }));

const { PUT } = await import("./route");

describe("PUT /api/seller/products/{id}", () => {
  it("satıcının gördüğü stoku api'ye iletir", async () => {
    updateListing.mockResolvedValue({ id: 7 });

    const response = await PUT(
      new Request("http://localhost:3000/api/seller/products/7", {
        method: "PUT",
        headers: { "Content-Type": "application/json", "sec-fetch-site": "same-origin" },
        body: JSON.stringify({ name: "Domates", stockQuantity: 5, expectedStockQuantity: 8, sellerId: 999 }),
      }),
      { params: Promise.resolve({ id: "7" }) },
    );

    expect(response.status).toBe(200);
    const [, id, forwarded] = updateListing.mock.calls[0] as [string, number, Record<string, unknown>];
    expect(id).toBe(7);
    expect(forwarded).toMatchObject({ stockQuantity: 5, expectedStockQuantity: 8 });
    expect(forwarded).not.toHaveProperty("sellerId");
  });
});
