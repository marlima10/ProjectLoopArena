import { Routes } from '@angular/router';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'DiscStrike Online',
    loadComponent: () => import('./home/home').then((m) => m.Home),
  },
  {
    path: '**',
    title: 'Página não encontrada · DiscStrike Online',
    loadComponent: () => import('./not-found/not-found').then((m) => m.NotFound),
  },
];
