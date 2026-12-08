(() => {
  let dialogEl = null;

  function ensureDialog() {
    if (dialogEl && document.body.contains(dialogEl)) return dialogEl;

    const dialog = document.createElement('dialog');
    dialog.className = 'konvey-lightbox';
    dialog.setAttribute('closedby', 'any');
    dialog.setAttribute('aria-labelledby', 'konvey-lightbox-title');

    dialog.innerHTML = `
      <div class="konvey-lightbox__bar">
        <h1 id="konvey-lightbox-title" class="konvey-lightbox__title"></h1>
        <form method="dialog" class="konvey-lightbox__form">
          <button type="submit" class="konvey-lightbox__btn konvey-lightbox__btn--close" autofocus aria-label="Close expanded diagram">✕ Close</button>
        </form>
      </div>
      <div class="konvey-lightbox__stage">
        <img class="konvey-lightbox__img" alt="" />
      </div>
    `;

    dialog.addEventListener('close', () => {
      dialog.returnValue = '';
    });

    // Fallback for browsers without native closedby="any" support (e.g. Safari)
    if (!('closedBy' in HTMLDialogElement.prototype)) {
      const outside = (e) => {
        const r = dialog.getBoundingClientRect();
        return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
      };
      let pressedOutside = false;
      dialog.addEventListener('pointerdown', (e) => {
        pressedOutside = outside(e);
      });
      dialog.addEventListener('pointerup', (e) => {
        if (pressedOutside && outside(e)) dialog.close();
      });
    }

    document.body.appendChild(dialog);
    dialogEl = dialog;
    return dialog;
  }

  function openLightbox(sourceImg) {
    const dialog = ensureDialog();
    const title = dialog.querySelector('#konvey-lightbox-title');
    const img = dialog.querySelector('.konvey-lightbox__img');
    const caption = sourceImg.getAttribute('alt') || 'Diagram';

    title.textContent = caption;
    img.src = sourceImg.currentSrc || sourceImg.src;
    img.alt = caption;

    if (!dialog.open) {
      dialog.showModal();
    }
  }

  function enhanceDiagrams() {
    document.querySelectorAll('img.konvey-diagram').forEach((img) => {
      if (img.dataset.lightboxReady === '1') return;
      img.dataset.lightboxReady = '1';
      img.setAttribute('tabindex', '0');
      img.setAttribute('title', 'Click to expand diagram');
    });
  }

  document.addEventListener('click', (event) => {
    const img = event.target.closest('img.konvey-diagram');
    if (!img) return;
    openLightbox(img);
  });

  document.addEventListener('keydown', (event) => {
    if (event.key !== 'Enter' && event.key !== ' ') return;
    const img = event.target.closest('img.konvey-diagram');
    if (!img) return;
    event.preventDefault();
    openLightbox(img);
  });

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', enhanceDiagrams);
  } else {
    enhanceDiagrams();
  }

  // Re-run on instant navigation (Zensical / MkDocs Material)
  if (typeof document$ !== 'undefined' && document$.subscribe) {
    document$.subscribe(enhanceDiagrams);
  }
})();
