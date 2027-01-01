import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router } from '@angular/router';
import { App } from '../app';
import { appConfig } from '../app.config';
import { FakeBroker } from './fake-broker';
import { ME } from './fixtures';

const CSRF = { headerName: 'X-CSRF-TOKEN', token: 'csrf-1' };

/** The whole application with its real routes, interceptors and STOMP client; only the server is simulated. */
export class AppHarness {
  readonly http: HttpTestingController;
  readonly page: HTMLElement;
  readonly broker = new FakeBroker();
  private readonly fixture: ComponentFixture<App>;

  constructor() {
    this.broker.install();
    TestBed.configureTestingModule({
      providers: [appConfig.providers, provideHttpClientTesting()],
    });
    this.http = TestBed.inject(HttpTestingController);
    this.fixture = TestBed.createComponent(App);
    this.page = this.fixture.nativeElement as HTMLElement;
    document.body.append(this.page);
  }

  get path(): string {
    return TestBed.inject(Router).url;
  }

  signIn(): void {
    this.http.expectOne('/api/v1/auth/me').flush(ME);
  }

  refuseSession(): void {
    this.refuse(this.http.expectOne('/api/v1/auth/me'), 401, 'UNAUTHENTICATED');
  }

  /** Lazy pages and guards take several turns to settle. */
  async open(url: string): Promise<void> {
    void TestBed.inject(Router).navigateByUrl(url);
    await this.settle();
  }

  async settle(): Promise<void> {
    for (let turn = 0; turn < 5; turn++) {
      await new Promise((resolve) => setTimeout(resolve, 2));
      await this.fixture.whenStable();
    }
  }

  /** Waits for the request, because lazy pages and polling start on their own time. */
  request(method: string, url: string): Promise<TestRequest> {
    return vi.waitFor(() =>
      this.http.expectOne((call) => call.method === method && call.url === url),
    );
  }

  async answer(method: string, url: string, body: object | null): Promise<TestRequest> {
    const request = await this.request(method, url);
    request.flush(body);
    await this.settle();
    return request;
  }

  async answerCsrf(token = CSRF.token): Promise<void> {
    await this.answer('GET', '/api/v1/auth/csrf', { ...CSRF, token });
  }

  /** Answers the first read of a page and the one that follows its realtime subscriptions. */
  async answerLive(url: string, body: object): Promise<void> {
    await this.answer('GET', url, body);
    await this.answerCsrf();
    await this.answer('GET', url, body);
  }

  /** The same when the page already had the CSRF token or an open connection. */
  async answerLiveAgain(url: string, body: object): Promise<void> {
    await this.answer('GET', url, body);
    await this.answer('GET', url, body);
  }

  async publish(destination: string, ...messages: unknown[]): Promise<void> {
    messages.forEach((message) => this.broker.publish(destination, message));
    await this.settle();
  }

  refuse(request: TestRequest, status: number, code: string, extra: object = {}): void {
    request.flush(
      { status, code, title: code, detail: `Recusado: ${code}`, ...extra },
      { status, statusText: code },
    );
  }

  // The caller names the element type, as in querySelector.
  // eslint-disable-next-line @typescript-eslint/no-unnecessary-type-parameters
  find<T extends Element = HTMLElement>(selector: string): T {
    const found = this.page.querySelector<T>(selector);
    if (!found) {
      throw new Error(`Element not found: ${selector}`);
    }
    return found;
  }

  button(text: string): HTMLButtonElement {
    const found = [...this.page.querySelectorAll('button')].find(
      (button) => button.textContent.trim() === text,
    );
    if (!found) {
      throw new Error(`Button not found: ${text}`);
    }
    return found;
  }

  async click(text: string): Promise<void> {
    this.button(text).click();
    await this.settle();
  }

  get text(): string {
    return this.find('main').textContent.replace(/\s+/g, ' ');
  }

  destroy(): void {
    this.fixture.destroy();
    this.page.remove();
    vi.unstubAllGlobals();
    sessionStorage.clear();
  }
}
