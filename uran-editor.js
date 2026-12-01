/* Uran Accessible Editor — first foundation milestone.
   Keeps the existing Uran upload and Firestore flow intact. */
(function () {
  'use strict';
  var MAX_SECONDS = 180;
  var MAX_BYTES = 50 * 1024 * 1024;
  var form = document.getElementById('uranAddForm');
  var fileInput = document.getElementById('uranVideoFile');
  var caption = document.getElementById('uranShortCaption');
  var status = document.getElementById('shortsStatus');
  if (!form || !fileInput || !status || form.dataset.uranEditorReady === 'yes') return;
  form.dataset.uranEditorReady = 'yes';

  var selectedDuration = null;
  var selectedFile = null;
  var trimStart = 0;
  var trimEnd = null;
  var mode = 'simple';
  var panel = document.createElement('section');
  panel.id = 'uranAccessibleEditor';
  panel.setAttribute('aria-labelledby', 'uranEditorHeading');
  panel.style.cssText = 'display:grid;gap:12px;padding:12px;margin:8px 0;border:1px solid #9ca3af;border-radius:12px;';
  var heading = document.createElement('h3');
  heading.id = 'uranEditorHeading';
  heading.textContent = 'Uran video editor';
  panel.appendChild(heading);

  var modeGroup = document.createElement('div');
  modeGroup.setAttribute('role', 'group');
  modeGroup.setAttribute('aria-label', 'Choose editor mode');
  modeGroup.style.cssText = 'display:flex;flex-wrap:wrap;gap:8px;';
  var simpleButton = document.createElement('button');
  simpleButton.type = 'button';
  simpleButton.textContent = 'Simple Mode';
  simpleButton.setAttribute('aria-pressed', 'true');
  var advancedButton = document.createElement('button');
  advancedButton.type = 'button';
  advancedButton.textContent = 'Advanced Mode';
  advancedButton.setAttribute('aria-pressed', 'false');
  [simpleButton, advancedButton].forEach(function (button) {
    button.className = 'action';
    modeGroup.appendChild(button);
  });
  panel.appendChild(modeGroup);

  var modeDescription = document.createElement('p');
  modeDescription.id = 'uranEditorModeDescription';
  modeDescription.setAttribute('role', 'status');
  modeDescription.setAttribute('aria-live', 'polite');
  panel.appendChild(modeDescription);

  var fileInfo = document.createElement('p');
  fileInfo.id = 'uranEditorFileInfo';
  fileInfo.setAttribute('role', 'status');
  fileInfo.setAttribute('aria-live', 'polite');
  fileInfo.textContent = 'Video select karne ke baad duration aur format ki checking yahin sunai degi.';
  panel.appendChild(fileInfo);

  var trimGroup = document.createElement('fieldset');
  trimGroup.style.cssText = 'display:grid;gap:8px;border:1px solid #9ca3af;border-radius:8px;padding:10px;';
  var trimLegend = document.createElement('legend');
  trimLegend.textContent = 'Video trim';
  trimGroup.appendChild(trimLegend);
  var startLabel = document.createElement('label');
  startLabel.htmlFor = 'uranTrimStart';
  startLabel.textContent = 'Start time in seconds';
  var startInput = document.createElement('input');
  startInput.id = 'uranTrimStart';
  startInput.type = 'number';
  startInput.min = '0';
  startInput.step = '0.1';
  startInput.value = '0';
  startInput.setAttribute('aria-describedby', 'uranTrimHelp');
  var endLabel = document.createElement('label');
  endLabel.htmlFor = 'uranTrimEnd';
  endLabel.textContent = 'End time in seconds';
  var endInput = document.createElement('input');
  endInput.id = 'uranTrimEnd';
  endInput.type = 'number';
  endInput.min = '0.1';
  endInput.step = '0.1';
  endInput.placeholder = 'Video ke end tak';
  endInput.setAttribute('aria-describedby', 'uranTrimHelp');
  var trimHelp = document.createElement('p');
  trimHelp.id = 'uranTrimHelp';
  trimHelp.textContent = 'Example: Start 5 aur End 25 ka matlab 5 se 25 seconds tak ka hissa. Maximum final video 180 seconds.';
  trimGroup.append(startLabel, startInput, endLabel, endInput, trimHelp);
  panel.appendChild(trimGroup);

  var advancedNote = document.createElement('section');
  advancedNote.id = 'uranAdvancedEditorNote';
  advancedNote.hidden = true;
  advancedNote.setAttribute('aria-labelledby', 'uranAdvancedHeading');
  var advancedHeading = document.createElement('h4');
  advancedHeading.id = 'uranAdvancedHeading';
  advancedHeading.textContent = 'Advanced timeline editor';
  var advancedText = document.createElement('p');
  advancedText.textContent = 'Advanced timeline, multiple clips, clip reorder, transitions, audio tracks, captions, filters aur effects agle development phase mein jode jayenge. Is first phase mein accessible mode selection aur single-video trim taiyar kiya ja raha hai.';
  advancedNote.append(advancedHeading, advancedText);
  panel.appendChild(advancedNote);

  var preview = document.createElement('video');
  preview.id = 'uranEditorPreview';
  preview.controls = true;
  preview.preload = 'metadata';
  preview.playsInline = true;
  preview.hidden = true;
  preview.style.cssText = 'display:block;width:100%;max-height:360px;background:#111;';
  preview.setAttribute('aria-label', 'Selected Uran video preview');
  panel.appendChild(preview);

  var formButton = document.getElementById('uranUploadButton');
  if (formButton) form.insertBefore(panel, formButton);

  function announce(message) {
    fileInfo.textContent = message;
    status.textContent = message;
  }
  function updateMode(nextMode) {
    mode = nextMode;
    var simple = mode === 'simple';
    simpleButton.setAttribute('aria-pressed', String(simple));
    advancedButton.setAttribute('aria-pressed', String(!simple));
    modeDescription.textContent = simple
      ? 'Simple Mode selected. Video select karein, duration check karein aur start/end time se trim karein.'
      : 'Advanced Mode selected. Advanced multi-clip timeline aur effects agle phase mein implement honge. Abhi single-video trim available hai.';
    advancedNote.hidden = simple;
  }
  simpleButton.addEventListener('click', function () { updateMode('simple'); });
  advancedButton.addEventListener('click', function () { updateMode('advanced'); });
  updateMode('simple');

  function readMetadata(file) {
    return new Promise(function (resolve, reject) {
      var url = URL.createObjectURL(file);
      var video = document.createElement('video');
      video.preload = 'metadata';
      video.onloadedmetadata = function () {
        var duration = Number(video.duration);
        URL.revokeObjectURL(url);
        if (!Number.isFinite(duration) || duration <= 0) reject(new Error('Video ki duration read nahi ho saki.'));
        else resolve(duration);
      };
      video.onerror = function () {
        URL.revokeObjectURL(url);
        reject(new Error('Browser is video ki details read nahi kar saka. MP4 ya WebM file dobara check karein.'));
      };
      video.src = url;
    });
  }

  fileInput.addEventListener('change', async function () {
    selectedFile = fileInput.files && fileInput.files[0] || null;
    selectedDuration = null;
    trimStart = 0;
    trimEnd = null;
    startInput.value = '0';
    endInput.value = '';
    preview.pause();
    preview.removeAttribute('src');
    preview.load();
    preview.hidden = true;
    if (!selectedFile) {
      announce('Koi video select nahi kiya gaya.');
      return;
    }
    if (selectedFile.type !== 'video/mp4' && selectedFile.type !== 'video/webm') {
      announce('Upload rok diya gaya: sirf MP4 ya WebM video allowed hai.');
      fileInput.value = '';
      selectedFile = null;
      return;
    }
    if (selectedFile.size > MAX_BYTES) {
      announce('Upload rok diya gaya: video 50 MB se bada hai.');
      fileInput.value = '';
      selectedFile = null;
      return;
    }
    announce('Video ki duration check ho rahi hai. Aap caption likh sakte hain; checking background mein chalegi.');
    try {
      selectedDuration = await readMetadata(selectedFile);
      if (selectedDuration > MAX_SECONDS) {
        announce('Upload rok diya gaya: video ' + Math.ceil(selectedDuration) + ' seconds ka hai. Maximum 180 seconds, yani 3 minute allowed hain.');
        fileInput.value = '';
        selectedFile = null;
        selectedDuration = null;
        return;
      }
      trimEnd = selectedDuration;
      endInput.value = String(Math.round(selectedDuration * 10) / 10);
      preview.src = URL.createObjectURL(selectedFile);
      preview.hidden = false;
      announce('Video check pass: duration ' + Math.floor(selectedDuration / 60) + ' minute ' + Math.round(selectedDuration % 60) + ' seconds. MP4/WebM aur 50 MB limit bhi pass. Trim controls available hain.');
    } catch (error) {
      announce('Video check complete nahi hui: ' + error.message);
      fileInput.value = '';
      selectedFile = null;
      selectedDuration = null;
    }
  });

  window.uranEditorValidateBeforeUpload = async function (file) {
    if (!file || file !== selectedFile || selectedDuration === null) {
      throw new Error('Pehle video select karein aur duration checking complete hone dein.');
    }
    var start = Number(startInput.value || 0);
    var end = endInput.value === '' ? selectedDuration : Number(endInput.value);
    if (!Number.isFinite(start) || !Number.isFinite(end) || start < 0 || end <= start || end > selectedDuration) {
      throw new Error('Trim time sahi nahi hai. Start zero ya usse zyada aur End, Start se bada aur video duration ke andar hona chahiye.');
    }
    if (end - start > MAX_SECONDS) throw new Error('Trim ke baad video 3 minute se lamba nahi ho sakta.');
    return { startSeconds: start, endSeconds: end, durationSeconds: end - start };
  };
  window.uranEditorGetDeliveryUrl = function (url, edit) {
    if (!edit || (edit.startSeconds <= 0 && edit.durationSeconds >= selectedDuration)) return url;
    var transformation = 'so_' + edit.startSeconds + ',du_' + edit.durationSeconds;
    return String(url).replace('/upload/', '/upload/' + transformation + '/');
  };
})();