import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';

@Component({
  selector: 'app-not-found',
  imports: [RouterLink],
  template: `
    <section class="panel">
      <h1>Página não encontrada</h1>
      <p>O endereço que você abriu não existe no DiscStrike.</p>
      <a routerLink="/">Voltar para a página inicial</a>
    </section>
  `,
})
export class NotFound {}
