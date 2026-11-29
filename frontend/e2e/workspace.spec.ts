import { expect, test } from '@playwright/test'

test('register, sign in, clarify Show analytics, view results, and reload history', async ({
  page,
}) => {
  const email = `e2e-${Date.now()}@example.invalid`
  const password = 'Playwright-Test-Password-123'

  await page.goto('/register')
  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill(password)
  await page.getByRole('button', { name: 'Create account' }).click()
  await expect(
    page.getByText('Account created. Sign in to continue.'),
  ).toBeVisible()

  await page.getByLabel('Email').fill(email)
  await page.getByLabel('Password').fill(password)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page).toHaveURL(/\/workspace/)

  await page.getByRole('button', { name: 'Show analytics' }).click()
  await expect(page.getByText(/What kind of analytics result/i)).toBeVisible()

  await page.getByRole('button', { name: 'List' }).click()
  await expect(page.getByText(/Which analytics records/i)).toBeVisible()

  await page.getByRole('button', { name: 'Orders' }).click()
  await expect(page.getByRole('tab', { name: /Table/i })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Export CSV' })).toBeVisible()

  // Reload preserves conversation history in the sidebar and message pane
  await page.reload()
  await expect(page.getByText('Show analytics')).toBeVisible()
})
