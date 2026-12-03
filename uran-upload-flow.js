/* Uran two-step upload flow.
   Screen-reader friendly step navigation; the Cloudinary upload still runs
   only after the final submit button on Step 2. */
(function () {
  'use strict';

  var form = document.getElementById('uranAddForm');
  var step1 = document.getElementById('uranUploadStep1');
  var step2 = document.getElementById('uranUploadStep2');
  var fileInput = document.getElementById('uranVideoFile');
  var captionInput = document.getElementById('uranShortCaption');
  var nextButton = document.getElementById('uranNextButton');
  var backButton = document.getElementById('uranBackButton');
  var cancelButton = document.getElementById('uranCancelButton');
  var status = document.getElementById('shortsStatus');
  var feed = document.getElementById('shortsFeed');
  var intro = document.getElementById('uranIntro');

  if (!form || !step1 || !step2 || !fileInput || !nextButton || !backButton || !cancelButton || form.dataset.uranFlowReady === 'yes') return;
  form.dataset.uranFlowReady = 'yes';

  var editorReady = false;
  var advancing = false;

  function announce(message) {
    if (status) status.textContent = message;
  }

  function showStep(number, focusTarget) {
    var first = number === 1;
    step1.hidden = !first;
    step2.hidden = first;
    if (focusTarget) {
      window.setTimeout(function () {
        focusTarget.focus({ preventScroll: true });
        if (typeof focusTarget.scrollIntoView === 'function') {
          focusTarget.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }
      }, 0);
    }
  }

  function showFeedPage() {
    form.hidden = true;
    if (feed) feed.hidden = false;
    if (intro) intro.hidden = false;
  }

  function openUploadWizard() {
    if (typeof window.uranEditorReset === 'function') {
      window.uranEditorReset();
    } else {
      fileInput.value = '';
    }
    editorReady = false;
    advancing = false;
    nextButton.hidden = true;
    nextButton.disabled = true;
    if (captionInput) captionInput.value = '';
    showStep(1, fileInput);
    form.hidden = false;
    if (feed) feed.hidden = true;
    if (intro) intro.hidden = true;
    announce('Step 1. Pehle MP4 ya WebM video choose karein. Video check hone ke baad Next button milega.');
  }

  fileInput.addEventListener('change', function () {
    editorReady = false;
    nextButton.hidden = true;
    nextButton.disabled = true;
    if (!step2.hidden) showStep(1, fileInput);
  });

  document.addEventListener('indian-uran-editor-ready', function (event) {
    editorReady = !!(event.detail && event.detail.ready);
    nextButton.hidden = !editorReady;
    nextButton.disabled = !editorReady;
    if (editorReady) {
      announce('Video select ho gaya aur check complete hai. Ab edit karein. Edit complete hone par Next dabayein.');
    }
  });

  nextButton.addEventListener('click', async function () {
    if (advancing || !editorReady) return;
    var file = fileInput.files && fileInput.files[0];
    if (!file) {
      announce('Pehle video choose karein.');
      fileInput.focus();
      return;
    }
    advancing = true;
    nextButton.disabled = true;
    announce('Video edit aur final file ki checking ho rahi hai...');
    try {
      if (typeof window.uranEditorValidateBeforeUpload !== 'function') {
        throw new Error('Uran editor load nahi hua. Page refresh karke dobara try karein.');
      }
      await window.uranEditorValidateBeforeUpload(file);
      if (typeof window.uranEditorPrepareUpload !== 'function') {
        throw new Error('Edited video prepare nahi ho saka.');
      }
      var prepared = await window.uranEditorPrepareUpload();
      if (!prepared || !['video/mp4', 'video/webm'].includes(prepared.type)) {
        throw new Error('Final edited video MP4 ya WebM format mein nahi hai.');
      }
      if (prepared.size > 50 * 1024 * 1024) {
        throw new Error('Final edited video 50 MB se bada hai.');
      }
      showStep(2, document.getElementById('uranUploadStep2Heading'));
      announce('Step 2. Ab caption likhein. Upload Uran Video button dabane par hi video upload hoga.');
    } catch (error) {
      announce(error && error.message ? error.message : 'Video check nahi ho saka.');
      nextButton.disabled = false;
    } finally {
      advancing = false;
    }
  });

  backButton.addEventListener('click', function () {
    showStep(1, nextButton);
    nextButton.disabled = !editorReady;
    announce('Aap video edit wale Step 1 par wapas aa gaye hain.');
  });

  cancelButton.addEventListener('click', function () {
    if (typeof window.indianNavigate === 'function') window.indianNavigate('uran-feed');
    showFeedPage();
    var heading = document.getElementById('uranTitle');
    if (heading) {
      window.setTimeout(function () { heading.focus({ preventScroll: true }); }, 0);
    }
    announce('Uran feed par wapas aa gaye hain. Upload abhi shuru nahi hua.');
  });

  form.addEventListener('submit', function (event) {
    if (step2.hidden) {
      event.preventDefault();
      event.stopImmediatePropagation();
      announce('Pehle video select aur edit karein. Phir Next dabayein.');
    }
  }, true);

  document.addEventListener('indian-uran-upload-success', function () {
    if (typeof window.indianNavigate === 'function') window.indianNavigate('uran-feed');
    showFeedPage();
    var heading = document.getElementById('uranTitle');
    if (heading) {
      window.setTimeout(function () { heading.focus({ preventScroll: true }); }, 0);
    }
    if (typeof window.renderIndianUran === 'function') {
      try { window.renderIndianUran(); } catch (error) { console.warn('Uran feed refresh failed', error); }
    }
  });

  window.indianOpenUranUploadWizard = openUploadWizard;
  window.indianShowUranFeedPage = showFeedPage;

  showFeedPage();
})();