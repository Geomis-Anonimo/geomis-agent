// Constante estática (sem conteúdo de usuário), usada no <head> do layout raiz.
/** Roda no <head> antes da pintura: evita piscar o tema errado. */
export const THEME_BOOT = `try{var t=localStorage.getItem("geomis_theme");if(t==="light"||t==="dark")document.documentElement.setAttribute("data-theme",t)}catch(e){}`;
