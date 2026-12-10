import AxeBuilder from '@axe-core/playwright'
import { expect, type Page } from '@playwright/test'

export async function evidence(page: Page, name: string, folder = 'revisao-13a') {
  await page.evaluate(() => document.fonts.ready)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(page.viewportSize()!.width)
  if (process.env.SYSFATI_E2E_PACKAGED === '1') return
  const batch = process.env.SYSFATI_EVIDENCE_BATCH
  const directory = batch ? `${batch}/${folder}` : folder
  await page.screenshot({ path: `.validation/evidencias/${directory}/${name}.png`, fullPage: true, animations: 'disabled' })
}

export async function accessibility(page: Page) {
  const result = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21aa', 'wcag22aa']).analyze()
  expect(result.violations.map(({ id, nodes }) => ({ id, nodes: nodes.map(node => node.target) }))).toEqual([])
}
