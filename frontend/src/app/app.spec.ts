import { Location } from '@angular/common';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { App } from './app';
import { appConfig } from './app.config';

describe('App', () => {
  let fixture: ComponentFixture<App>;
  let page: HTMLElement;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: appConfig.providers });
    fixture = TestBed.createComponent(App);
    page = fixture.nativeElement as HTMLElement;
    document.body.append(page);
  });

  afterEach(() => page.remove());

  async function open(url: string): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(url);
    await fixture.whenStable();
  }

  function element(selector: string): HTMLElement {
    const found = page.querySelector<HTMLElement>(selector);
    if (!found) {
      throw new Error(`Element not found: ${selector}`);
    }
    return found;
  }

  it('shows the home page and says online play is not available yet', async () => {
    await open('/');

    expect(document.title).toBe('DiscStrike Online');
    expect(element('main h1').textContent).toBe('DiscStrike Online');
    expect(element('main').textContent).toContain('Ainda não é possível jogar online');
  });

  it('shows the not-found page for an unknown address', async () => {
    await open('/sala/inexistente');

    expect(document.title).toBe('Página não encontrada · DiscStrike Online');
    expect(element('main h1').textContent).toBe('Página não encontrada');
  });

  it.each(['main a', 'header a'])('returns home through the "%s" link', async (link) => {
    await open('/sala/inexistente');

    element(link).click();
    await fixture.whenStable();

    expect(TestBed.inject(Location).path()).toBe('');
    expect(element('main h1').textContent).toBe('DiscStrike Online');
  });

  it('names the brand link for screen readers', async () => {
    await open('/');

    expect(element('header a').getAttribute('aria-label')).toBe('DiscStrike, página inicial');
    expect(element('header img').getAttribute('alt')).toBe('');
  });

  it('skips to the content without leaving the current page', async () => {
    await open('/sala/inexistente');
    const click = new MouseEvent('click', { bubbles: true, cancelable: true });

    element('.skip-link').dispatchEvent(click);

    expect(document.activeElement).toBe(element('main'));
    expect(click.defaultPrevented).toBe(true);
    expect(TestBed.inject(Location).path()).toBe('/sala/inexistente');
  });
});
