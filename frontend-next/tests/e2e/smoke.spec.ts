import { test, expect } from "@playwright/test";

const ROUTES = ["/", "/auth", "/models", "/observability"];

test.describe("AgentForge E2E & Security Smoke", () => {
  test("serves hardened security headers on core routes", async ({ request }) => {
    for (const route of ROUTES) {
      const res = await request.get(route);
      expect(res.status(), `${route} should return 200`).toBe(200);
      const headers = res.headers();
      expect(headers["x-content-type-options"]).toBe("nosniff");
      expect(headers["x-frame-options"]).toBe("DENY");
      expect(headers["content-security-policy"]).toBeTruthy();
      expect(headers["x-powered-by"]).toBeUndefined();
    }
  });

  test("renders auth view without console errors on desktop and mobile", async ({ page }) => {
    const errors: string[] = [];
    page.on("pageerror", (err) => errors.push(err.message));

    await page.setViewportSize({ width: 1280, height: 800 });
    await page.goto("/auth");
    await expect(page.locator("body")).toContainText(/AgentForge/i);

    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto("/auth");
    await expect(page.locator("body")).toContainText(/AgentForge/i);

    expect(errors).toEqual([]);
  });

  test("navigates models and observability pages cleanly", async ({ page }) => {
    await page.goto("/models");
    await expect(page.locator("body")).toBeVisible();
    await page.goto("/observability");
    await expect(page.locator("body")).toBeVisible();
  });
});
