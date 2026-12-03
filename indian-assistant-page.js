/* Indian Assistant controls: loaded only when the user opens the Assistant page. */
(function () {
  'use strict';

  window.indianRenderAssistantPage = function (section) {
    if (!section || section.dataset.pageBuilt === 'true') return;

    section.setAttribute('aria-labelledby', 'indianAssistantTitle');
    section.innerHTML =
      '<h2 id="indianAssistantTitle" tabindex="-1">Indian Assistant</h2>' +
      '<p id="indianAssistantStatus" role="status" aria-live="polite">' +
        'Assistant की स्थिति जाँची जा रही है…' +
      '</p>' +
      '<div class="indian-contact-form" aria-label="Indian Assistant controls">' +
        '<button type="button" id="indianAssistantEnable">Assistant चालू करें</button>' +
        '<button type="button" id="indianAssistantDisable">Assistant बंद करें</button>' +
        '<button type="button" id="indianAssistantOpen">Assistant खोलें</button>' +
      '</div>' +
      '<p>Assistant चालू करने पर स्क्रीन पर floating button दिखाने की अनुमति माँगी जा सकती है। ' +
        'बटन दबाकर voice command दें।</p>' +
      '<p>Power Button से खोलने के लिए Android की Default Assistant settings में Indian चुनें। ' +
        'यह सुविधा फोन और निर्माता के समर्थन पर निर्भर करती है।</p>' +
      '<p>Offline voice command के लिए फोन में Android on-device speech recognition और भाषा का offline model उपलब्ध होना चाहिए।</p>';

    section.dataset.pageBuilt = 'true';

    var status = section.querySelector('#indianAssistantStatus');
    var enable = section.querySelector('#indianAssistantEnable');
    var disable = section.querySelector('#indianAssistantDisable');
    var open = section.querySelector('#indianAssistantOpen');
    var isIndianAndroidApp = /IndianAndroidApp/.test(navigator.userAgent);

    function sendNativeAction(action) {
      if (!isIndianAndroidApp) {
        if (status) {
          status.textContent = 'ये controls Indian Android app के अंदर ही काम करते हैं।';
        }
        return;
      }
      if (status) {
        status.textContent = action === 'enable'
          ? 'Indian Assistant चालू किया जा रहा है…'
          : action === 'disable'
            ? 'Indian Assistant बंद किया जा रहा है…'
            : 'Indian Assistant खोला जा रहा है…';
      }
      window.location.href = 'indianassistant://' + action;
    }

    if (enable) enable.addEventListener('click', function () { sendNativeAction('enable'); });
    if (disable) disable.addEventListener('click', function () { sendNativeAction('disable'); });
    if (open) open.addEventListener('click', function () { sendNativeAction('open'); });

    if (!isIndianAndroidApp) {
      if (status) {
        status.textContent = 'ये controls Indian Android app में उपलब्ध हैं। इस पेज को Indian app में खोलें।';
      }
      [enable, disable, open].forEach(function (button) {
        if (button) button.disabled = true;
      });
      return;
    }

    window.indianAssistantNativeState = function (enabled, floating) {
      if (!status) return;
      if (!enabled) {
        status.textContent = 'Indian Assistant बंद है। इसे चालू करने के लिए ऊपर का बटन दबाएँ।';
      } else if (floating) {
        status.textContent = 'Indian Assistant चालू है और floating button भी चालू है।';
      } else {
        status.textContent = 'Indian Assistant चालू है, लेकिन floating button बंद है। इसे चालू करने के लिए Assistant खोलें।';
      }
    };

    // Ask the trusted Android WebView to report the saved ON/OFF state.
    window.location.href = 'indianassistant://sync';
  };
})();
