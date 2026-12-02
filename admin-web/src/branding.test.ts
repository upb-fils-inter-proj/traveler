import { describe, expect, it } from 'vitest'
import html from '../index.html?raw'
import favicon from '../public/favicon.svg?raw'
import logo from '../public/traveler-logo.svg?raw'

describe('branding', () => {
  it('titles the page and points the favicon at the Traveler mark', () => {
    expect(html).toContain('<title>Traveler admin</title>')
    expect(html).toContain('href="/favicon.svg"')
    expect(favicon).toContain('#3F3170')
  })

  it('ships the logo without a font dependency', () => {
    expect(logo).toContain('#3F3170')
    expect(logo).not.toContain('<text')
  })
})
