import { expect, test } from '@playwright/test'

test('real backend registration, clarification, results and reload', async ({
  page,
}) => {
  test.skip(!process.env.E2E_BACKEND_URL, 'Requires isolated backend fixture')
  const email = 'browser@example.invalid'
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
  const tour = page.getByRole('dialog')
  await expect(
    tour.getByRole('heading', { name: 'Welcome to QuerySense AI' }),
  ).toBeVisible()
  await tour.getByRole('button', { name: 'Skip tour' }).click()
  await page.getByRole('button', { name: /New conversation/i }).click()
  await expect(page.getByText(/Status: CREATED/)).toBeVisible()
  await page.getByRole('button', { name: 'Show analytics' }).click()
  const clarification = page.getByRole('region', {
    name: 'Clarification required',
  })
  await clarification.getByRole('button', { name: 'List', exact: true }).click()
  await clarification
    .getByRole('textbox', { name: 'Custom clarification answer' })
    .fill('Orders')
  await clarification.getByRole('button', { name: 'Reply' }).click()
  await expect(page.getByRole('button', { name: 'Export CSV' })).toBeVisible()
  await page.reload()
  await expect(page.getByText(/Status: COMPLETED/)).toBeVisible()
  await expect(
    page
      .getByRole('article', { name: 'User message' })
      .getByText('Show analytics', { exact: true }),
  ).toBeVisible()
})
