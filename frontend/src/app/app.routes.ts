import { Routes } from '@angular/router';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'Loop Arena',
    loadComponent: () => import('./home/home').then((m) => m.Home),
  },
  {
    path: '**',
    title: 'Página não encontrada · Loop Arena',
    loadComponent: () => import('./not-found/not-found').then((m) => m.NotFound),
  },
];
