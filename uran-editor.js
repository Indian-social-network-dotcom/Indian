/* Uran Accessible Editor — multi-clip browser editor.
   Native controls are used throughout for keyboard, NVDA and TalkBack access. */
(function () {
  'use strict';
  var MAX_SECONDS = 180;
  var MAX_BYTES = 50 * 1024 * 1024;
  var form = document.getElementById('uranAddForm');
  var fileInput = document.getElementById('uranVideoFile');
  var status = document.getElementById('shortsStatus');
  if (!form || !fileInput || !status || form.dataset.uranEditorReady === 'yes') return;
  form.dataset.uranEditorReady = 'yes';
  fileInput.multiple = false;
  fileInput.accept = 'video/mp4,video/webm';

  var clips = [];
  var mode = 'simple';
  var musicFile = null;
  var musicVolume = 0.35;
  var filterName = 'none';
  var transitionName = 'cut';
  var playbackSpeed = 1;
  var captionText = '';
  var previewUrl = '';
  var clipCounter = 0;
  var panel = document.createElement('section');
  panel.id = 'uranAccessibleEditor';
  panel.setAttribute('aria-labelledby', 'uranEditorHeading');
  panel.style.cssText = 'display:grid;gap:12px;padding:12px;margin:8px 0;border:1px solid #9ca3af;border-radius:12px;';
  function node(tag, text, parent) {
    var el = document.createElement(tag);
    if (text !== undefined && text !== null) el.textContent = text;
    if (parent) parent.appendChild(el);
    return el;
  }
  function label(text, control, parent) {
    var l = node('label', text, parent);
    l.htmlFor = control.id;
    return l;
  }
  function button(text, parent, handler) {
    var b = node('button', text, parent);
    b.type = 'button';
    b.className = 'action';
    b.addEventListener('click', handler);
    return b;
  }
  var panelHeading = node('h3', 'Uran Video Editor', panel);
  panelHeading.id = 'uranEditorHeading';
  var modeGroup = node('div', null, panel);
  modeGroup.setAttribute('role', 'group');
  modeGroup.setAttribute('aria-label', 'Editor mode');
  modeGroup.style.cssText = 'display:flex;gap:8px;flex-wrap:wrap;';
  var simpleButton = button('Simple Mode', modeGroup, function () { setMode('simple'); });
  var advancedButton = button('Advanced Mode', modeGroup, function () { setMode('advanced'); });
  simpleButton.setAttribute('aria-pressed', 'true');
  advancedButton.setAttribute('aria-pressed', 'false');
  var modeStatus = node('p', 'Simple Mode: ek video select karein aur zarurat ho to trim karein.', panel);
  modeStatus.setAttribute('role', 'status');
  modeStatus.setAttribute('aria-live', 'polite');
  var live = node('p', 'Video select karne ke baad checking yahan announce hogi.', panel);
  live.id = 'uranEditorLive';
  live.setAttribute('role', 'status');
  live.setAttribute('aria-live', 'polite');
  live.setAttribute('aria-atomic', 'true');

  var trimSet = node('fieldset', null, panel);
  trimSet.style.cssText = 'display:grid;gap:8px;border:1px solid #9ca3af;padding:10px;border-radius:8px;';
  node('legend', 'First video trim (seconds)', trimSet);
  var start = node('input', null, trimSet);
  start.id = 'uranTrimStart'; start.type = 'number'; start.min = '0'; start.step = '0.1'; start.value = '0';
  label('Start time', start, trimSet);
  var end = node('input', null, trimSet);
  end.id = 'uranTrimEnd'; end.type = 'number'; end.min = '0.1'; end.step = '0.1';
  label('End time', end, trimSet);
  node('p', 'Start aur End seconds mein bharein. Maximum final video 180 seconds hai.', trimSet);

  var safetyNote = node('p', 'Important: copyright fingerprint scan aur automatic adult/child-safety approval abhi server service se connect nahi hain. In checks ko active batakar upload nahi kiya jayega.', panel);
  safetyNote.setAttribute('role', 'note');

  var advanced = node('section', null, panel);
  advanced.id = 'uranAdvancedControls';
  advanced.hidden = true;
  node('h4', 'Advanced editing tools', advanced);
  node('p', 'Multiple clips ko order karein, har clip trim karein, split karein, music, captions, filters aur fade transition lagayein. Export WebM video banata hai.', advanced);
  var clipHeading = node('h5', 'Clip timeline', advanced);
  clipHeading.id = 'uranClipTimelineHeading';
  var clipList = node('ol', null, advanced);
  clipList.id = 'uranClipTimeline';
  clipList.setAttribute('aria-labelledby', 'uranClipTimelineHeading');
  var clipStatus = node('p', 'Abhi koi clip nahi hai.', advanced);
  clipStatus.setAttribute('role', 'status');
  clipStatus.setAttribute('aria-live', 'polite');

  var addMore = node('input', null, advanced);
  addMore.id = 'uranAddMoreClips'; addMore.type = 'file'; addMore.accept = 'video/mp4,video/webm'; addMore.multiple = true;
  label('Add more video clips', addMore, advanced);
  addMore.addEventListener('change', function () { addFiles(addMore.files); addMore.value = ''; });

  var transition = node('select', null, advanced);
  transition.id = 'uranTransition';
  [['cut','No transition (cut)'],['fade','Fade to black between clips']].forEach(function (item) {
    var option = node('option', item[1], transition); option.value = item[0];
  });
  label('Transition between clips', transition, advanced);
  transition.addEventListener('change', function () { transitionName = transition.value; invalidateExport(); });

  var filter = node('select', null, advanced);
  filter.id = 'uranFilter';
  [['none','Original'],['grayscale','Black and white'],['sepia','Sepia'],['contrast','High contrast'],['warm','Warm'],['cool','Cool']].forEach(function (item) {
    var option = node('option', item[1], filter); option.value = item[0];
  });
  label('Video filter', filter, advanced);
  filter.addEventListener('change', function () { filterName = filter.value; invalidateExport(); });

  var speed = node('select', null, advanced);
  speed.id = 'uranPlaybackSpeed';
  [['0.5','0.5x (slow)'],['0.75','0.75x'],['1','Normal 1x'],['1.25','1.25x'],['1.5','1.5x'],['2','2x (fast)']].forEach(function (item) {
    var option = node('option', item[1], speed); option.value = item[0]; if (item[0] === '1') option.selected = true;
  });
  label('Playback speed', speed, advanced);
  speed.addEventListener('change', function () { playbackSpeed = Number(speed.value) || 1; invalidateExport(); validateTotal(); });

  var caption = node('input', null, advanced);
  caption.id = 'uranCaptionOverlay'; caption.type = 'text'; caption.maxLength = 120;
  label('Caption on video (maximum 120 characters)', caption, advanced);
  caption.addEventListener('input', function () { captionText = caption.value; invalidateExport(); });

  var music = node('input', null, advanced);
  music.id = 'uranMusicTrack'; music.type = 'file'; music.accept = 'audio/*';
  label('Add background music (optional)', music, advanced);
  music.addEventListener('change', function () {
    musicFile = music.files && music.files[0] || null;
    invalidateExport();
    if (musicFile && musicFile.size > 20 * 1024 * 1024) {
      music.value = ''; musicFile = null;
      announce('Background music 20 MB se chhota hona chahiye.');
      return;
    }
    announce(musicFile ? 'Background music select ho gaya.' : 'Background music remove kar diya.');
  });
  var volume = node('input', null, advanced);
  volume.id = 'uranMusicVolume'; volume.type = 'range'; volume.min = '0'; volume.max = '100'; volume.step = '5'; volume.value = '35';
  label('Background music volume', volume, advanced);
  var volumeValue = node('output', '35%', advanced);
  volume.addEventListener('input', function () {
    musicVolume = Number(volume.value) / 100;
    invalidateExport();
    volumeValue.value = volume.value + '%';
    volumeValue.textContent = volume.value + '%';
  });

  var preview = node('video', null, panel);
  preview.id = 'uranEditorPreview'; preview.controls = true; preview.preload = 'metadata'; preview.playsInline = true;
  preview.hidden = true; preview.style.cssText = 'width:100%;max-height:360px;background:#111;';
  preview.setAttribute('aria-label', 'Selected Uran video preview');

  var exportButton = button('Create edited video', panel, async function () {
    try {
      exportButton.disabled = true;
      announce('Edited video render ho raha hai. Is dauran page band na karein.');
      var result = await renderEditedVideo();
      if (result.size > MAX_BYTES) throw new Error('Edited video 50 MB se bada ban gaya. Kam clips ya chhota duration select karein.');
      exportedFile = result;
      announce('Edited video taiyar hai. Size ' + (result.size / 1048576).toFixed(1) + ' MB. Ab Upload button use kar sakte hain.');
      var old = document.getElementById('uranExportPreview');
      if (old) URL.revokeObjectURL(old.src);
      var out = document.getElementById('uranExportPreview');
      if (!out) { out = node('video', null, panel); out.id = 'uranExportPreview'; out.controls = true; out.preload = 'metadata'; out.style.cssText = 'width:100%;max-height:360px;'; out.setAttribute('aria-label', 'Edited video preview'); }
      out.src = URL.createObjectURL(result);
      out.hidden = false;
    } catch (error) {
      exportedFile = null;
      announce('Video export nahi hua: ' + error.message);
    } finally { exportButton.disabled = false; }
  });
  exportButton.id = 'uranCreateEditedVideo';
  var exportedFile = null;
  function invalidateExport() {
    exportedFile = null;
    var previous = document.getElementById('uranExportPreview');
    if (previous) {
      previous.pause();
      if (previous.src) URL.revokeObjectURL(previous.src);
      previous.removeAttribute('src');
      previous.load();
      previous.hidden = true;
    }
  }
  var uploadButton = document.getElementById('uranUploadButton');
  var editorMount = document.getElementById('uranEditorMount');
  if (editorMount) editorMount.appendChild(panel);
  panel.hidden = true;

  function announce(message) {
    live.textContent = message;
    status.textContent = message;
  }
  function setMode(next) {
    mode = next;
    var simple = next === 'simple';
    simpleButton.setAttribute('aria-pressed', String(simple));
    advancedButton.setAttribute('aria-pressed', String(!simple));
    advanced.hidden = simple;
    trimSet.hidden = !simple;
    modeStatus.textContent = simple
      ? 'Simple Mode: ek video trim karein aur upload karein.'
      : 'Advanced Mode: multi-clip timeline, trim, split, reorder, music, caption, filter aur fade transition. Export se edited video banega.';
    if (uploadButton) uploadButton.textContent = simple ? 'Upload Uran Video' : 'Upload edited Uran Video';
    invalidateExport();
    exportButton.hidden = simple;
  }
  function readDuration(file) {
    return new Promise(function (resolve, reject) {
      var url = URL.createObjectURL(file);
      var v = document.createElement('video');
      v.preload = 'metadata';
      v.onloadedmetadata = function () {
        var d = Number(v.duration); URL.revokeObjectURL(url);
        if (!Number.isFinite(d) || d <= 0) reject(new Error('Video duration read nahi hui.'));
        else resolve(d);
      };
      v.onerror = function () { URL.revokeObjectURL(url); reject(new Error('Video read nahi ho saka. MP4/WebM file check karein.')); };
      v.src = url;
    });
  }
  async function addFiles(fileList) {
    var incoming = Array.from(fileList || []);
    if (!incoming.length) return;
    for (var i = 0; i < incoming.length; i++) {
      var file = incoming[i];
      if (!['video/mp4','video/webm'].includes(file.type)) { announce(file.name + ': sirf MP4/WebM allowed hai.'); continue; }
      if (file.size > MAX_BYTES) { announce(file.name + ': file 50 MB se badi hai.'); continue; }
      try {
        var duration = await readDuration(file);
        clips.push({ id: ++clipCounter, file: file, duration: duration, start: 0, end: duration });
        invalidateExport();
        if (clips.length === 1) {
          start.value = '0'; end.value = String(Math.round(duration * 10) / 10);
          selectedPreview(file);
        }
        renderClips();
        announce(file.name + ' check pass. Duration ' + duration.toFixed(1) + ' seconds.');
      } catch (error) { announce(file.name + ': ' + error.message); }
    }
    validateTotal();
    panel.hidden = clips.length === 0;
    document.dispatchEvent(new CustomEvent('indian-uran-editor-ready', {
      detail: { ready: clips.length > 0, clipCount: clips.length }
    }));
  }
  function selectedPreview(file) {
    if (previewUrl) URL.revokeObjectURL(previewUrl);
    previewUrl = URL.createObjectURL(file);
    preview.src = previewUrl; preview.hidden = false;
  }
  function totalDuration() {
    return clips.reduce(function (sum, clip) { return sum + Math.max(0, clip.end - clip.start); }, 0) / (mode === 'advanced' ? playbackSpeed : 1);
  }
  function validateTotal() {
    var seconds = totalDuration();
    clipStatus.textContent = clips.length + ' clips. Total selected duration ' + seconds.toFixed(1) + ' seconds.';
    if (seconds > MAX_SECONDS) announce('Total video 3 minute se lamba hai. Clip trim karein; maximum 180 seconds.');
  }
  function renderClips() {
    clipList.replaceChildren();
    clips.forEach(function (clip, index) {
      var li = node('li', null, clipList);
      li.style.cssText = 'border:1px solid #9ca3af;border-radius:8px;padding:10px;margin:8px 0;display:grid;gap:8px;';
      node('strong', 'Clip ' + (index + 1) + ': ' + clip.file.name, li);
      var s = node('input', null, li); s.type = 'number'; s.min = '0'; s.max = String(clip.duration); s.step = '0.1'; s.value = String(Math.round(clip.start * 10) / 10); s.id = 'uranClipStart' + clip.id;
      label('Clip start seconds', s, li);
      var e = node('input', null, li); e.type = 'number'; e.min = '0.1'; e.max = String(clip.duration); e.step = '0.1'; e.value = String(Math.round(clip.end * 10) / 10); e.id = 'uranClipEnd' + clip.id;
      label('Clip end seconds', e, li);
      function updateRange() {
        var a = Number(s.value), b = Number(e.value);
        if (!Number.isFinite(a) || !Number.isFinite(b) || a < 0 || b <= a || b > clip.duration) {
          announce('Clip ' + (index + 1) + ' ka trim time galat hai.'); return;
        }
        clip.start = a; clip.end = b; invalidateExport(); validateTotal();
      }
      s.addEventListener('change', updateRange); e.addEventListener('change', updateRange);
      var actions = node('div', null, li); actions.style.cssText = 'display:flex;flex-wrap:wrap;gap:6px;';
      var up = button('Move up', actions, function () { if (index > 0) { var x = clips[index - 1]; clips[index - 1] = clips[index]; clips[index] = x; invalidateExport(); renderClips(); } });
      up.disabled = index === 0;
      var down = button('Move down', actions, function () { if (index < clips.length - 1) { var x = clips[index + 1]; clips[index + 1] = clips[index]; clips[index] = x; invalidateExport(); renderClips(); } });
      down.disabled = index === clips.length - 1;
      button('Split at midpoint', actions, function () {
        var mid = (clip.start + clip.end) / 2;
        if (clip.end - clip.start < 1) { announce('Split ke liye clip kam se kam 1 second ki honi chahiye.'); return; }
        var second = { id: ++clipCounter, file: clip.file, duration: clip.duration, start: mid, end: clip.end };
        clip.end = mid; clips.splice(index + 1, 0, second); invalidateExport(); renderClips(); validateTotal();
      });
      button('Remove clip', actions, function () { clips.splice(index, 1); invalidateExport(); renderClips(); validateTotal(); });
    });
    validateTotal();
  }

  function canvasFilter() {
    if (filterName === 'grayscale') return 'grayscale(1)';
    if (filterName === 'sepia') return 'sepia(1)';
    if (filterName === 'contrast') return 'contrast(1.35) saturate(1.1)';
    if (filterName === 'warm') return 'sepia(.25) saturate(1.25)';
    if (filterName === 'cool') return 'hue-rotate(12deg) saturate(.85)';
    return 'none';
  }
  function renderEditedVideo() {
    return new Promise(async function (resolve, reject) {
      if (!clips.length) { reject(new Error('Pehle kam se kam ek video clip select karein.')); return; }
      if (totalDuration() > MAX_SECONDS || totalDuration() <= 0) { reject(new Error('Total edited video 180 seconds se zyada ya zero hai.')); return; }
      if (!window.MediaRecorder || !HTMLCanvasElement.prototype.captureStream) { reject(new Error('Is browser mein video export supported nahi hai. Latest Edge ya Chrome use karein.')); return; }
      var canvas = document.createElement('canvas');
      var video = document.createElement('video');
      video.playsInline = true; video.preload = 'auto'; video.crossOrigin = 'anonymous';
      var firstUrl = URL.createObjectURL(clips[0].file);
      video.src = firstUrl;
      try { await new Promise(function (ok, no) { video.onloadedmetadata = ok; video.onerror = no; }); }
      catch (e) { URL.revokeObjectURL(firstUrl); reject(new Error('First clip preview load nahi hua.')); return; }
      var scale = Math.min(1, 720 / Math.max(video.videoWidth, video.videoHeight));
      canvas.width = Math.max(2, Math.round(video.videoWidth * scale / 2) * 2);
      canvas.height = Math.max(2, Math.round(video.videoHeight * scale / 2) * 2);
      var ctx = canvas.getContext('2d');
      var stream = canvas.captureStream(30);
      var audioContext = null, audioDestination = null, videoSource = null, videoGain = null, musicElement = null;
      try {
        var AudioContextClass = window.AudioContext || window.webkitAudioContext;
        if (!AudioContextClass) throw new Error('Browser audio mixing supported nahi hai; audio ke saath export nahi ho sakta.');
        if (AudioContextClass) {
          audioContext = new AudioContextClass();
          audioDestination = audioContext.createMediaStreamDestination();
          videoSource = audioContext.createMediaElementSource(video);
          videoGain = audioContext.createGain(); videoGain.gain.value = 1;
          videoSource.connect(videoGain); videoGain.connect(audioDestination);
          if (musicFile) {
            musicElement = new Audio(URL.createObjectURL(musicFile));
            musicElement.preload = 'auto';
            var musicSource = audioContext.createMediaElementSource(musicElement);
            var musicGain = audioContext.createGain(); musicGain.gain.value = musicVolume;
            musicSource.connect(musicGain); musicGain.connect(audioDestination);
          }
          audioDestination.stream.getAudioTracks().forEach(function (track) { stream.addTrack(track); });
          await audioContext.resume();
        }
      } catch (audioError) {
        console.warn('Uran audio mixing unavailable', audioError);
        URL.revokeObjectURL(firstUrl);
        reject(new Error('Audio mixing start nahi hua: ' + (audioError.message || 'browser support check karein.')));
        return;
      }
      var mime = MediaRecorder.isTypeSupported('video/webm;codecs=vp9,opus') ? 'video/webm;codecs=vp9,opus' : 'video/webm';
      var recorder;
      try { recorder = new MediaRecorder(stream, { mimeType: mime, videoBitsPerSecond: 1500000, audioBitsPerSecond: 96000 }); }
      catch (e) { URL.revokeObjectURL(firstUrl); reject(new Error('Browser video recorder start nahi kar saka.')); return; }
      var chunks = [];
      recorder.ondataavailable = function (event) { if (event.data && event.data.size) chunks.push(event.data); };
      recorder.onerror = function () { reject(new Error('Video rendering ke dauran recorder error aaya.')); };
      recorder.onstop = function () {
        stream.getTracks().forEach(function (track) { track.stop(); });
        if (audioContext) audioContext.close().catch(function () {});
        URL.revokeObjectURL(firstUrl);
        if (musicElement && musicElement.src) URL.revokeObjectURL(musicElement.src);
        var blob = new Blob(chunks, { type: 'video/webm' });
        if (!blob.size) { reject(new Error('Edited video file khaali bani.')); return; }
        resolve(new File([blob], 'uran-edited-' + Date.now() + '.webm', { type: 'video/webm' }));
      };
      function draw() {
        if (recorder.state !== 'recording') return;
        ctx.save(); ctx.clearRect(0, 0, canvas.width, canvas.height);
        ctx.fillStyle = '#000'; ctx.fillRect(0, 0, canvas.width, canvas.height);
        ctx.filter = canvasFilter();
        var alpha = 1;
        if (transitionName === 'fade' && video.duration) {
          var remaining = Math.min(video.currentTime - activeClip.start, activeClip.end - video.currentTime);
          alpha = Math.max(0, Math.min(1, remaining / 0.45));
        }
        ctx.globalAlpha = alpha;
        try { ctx.drawImage(video, 0, 0, canvas.width, canvas.height); } catch (e) {}
        ctx.filter = 'none'; ctx.globalAlpha = 1;
        if (captionText) {
          ctx.font = 'bold ' + Math.max(22, Math.round(canvas.width * 0.045)) + 'px sans-serif';
          ctx.textAlign = 'center'; ctx.textBaseline = 'bottom';
          var words = captionText.split(/\s+/), lines = [], line = '';
          words.forEach(function (word) { var test = line ? line + ' ' + word : word; if (ctx.measureText(test).width > canvas.width - 40 && line) { lines.push(line); line = word; } else line = test; });
          if (line) lines.push(line);
          lines.slice(-3).forEach(function (text, i, arr) {
            var y = canvas.height - 36 - (arr.length - 1 - i) * 34;
            ctx.lineWidth = 4; ctx.strokeStyle = '#000'; ctx.fillStyle = '#fff'; ctx.strokeText(text, canvas.width / 2, y); ctx.fillText(text, canvas.width / 2, y);
          });
        }
        ctx.restore(); requestAnimationFrame(draw);
      }
      var activeClip = clips[0];
      try {
        recorder.start(1000);
        requestAnimationFrame(draw);
        for (var i = 0; i < clips.length; i++) {
          activeClip = clips[i];
          announce('Rendering clip ' + (i + 1) + ' of ' + clips.length + '.');
          var clipUrl = URL.createObjectURL(activeClip.file);
          video.pause(); video.src = clipUrl;
          await new Promise(function (ok, no) {
            video.onloadedmetadata = ok; video.onerror = no;
          });
          video.playbackRate = playbackSpeed;
          video.currentTime = activeClip.start;
          await new Promise(function (ok) {
            var ready = function () { video.removeEventListener('seeked', ready); ok(); };
            video.addEventListener('seeked', ready); if (Math.abs(video.currentTime - activeClip.start) < 0.02) { video.removeEventListener('seeked', ready); ok(); }
          });
          if (i === 0 && musicElement) {
            try { await musicElement.play(); }
            catch (e) { throw new Error('Background music play nahi ho saka. Audio file ya browser permission check karein.'); }
          }
          await video.play();
          await new Promise(function (ok, no) {
            var check = function () {
              if (video.currentTime >= activeClip.end - 0.04 || video.ended) { video.pause(); ok(); }
              else if (recorder.state !== 'recording') no(new Error('Recording ruk gayi.'));
              else requestAnimationFrame(check);
            };
            requestAnimationFrame(check);
          });
          URL.revokeObjectURL(clipUrl);
        }
        if (musicElement) musicElement.pause();
        recorder.stop();
      } catch (error) {
        try { if (recorder.state === 'recording') recorder.stop(); } catch (e) {}
        reject(new Error(error.message || 'Video render fail hua.'));
      }
    });
  }

  fileInput.addEventListener('change', function () {
    clips = []; invalidateExport(); clipCounter = 0;
    if (previewUrl) { URL.revokeObjectURL(previewUrl); previewUrl = ''; }
    preview.pause(); preview.removeAttribute('src'); preview.load(); preview.hidden = true;
    addFiles(fileInput.files);
  });
  window.uranEditorValidateBeforeUpload = async function (file) {
    if (!clips.length) throw new Error('Pehle video select karein aur checking complete hone dein.');
    if (mode === 'advanced') {
      if (!exportedFile) throw new Error('Advanced Mode mein pehle Create edited video button dabayein.');
      if (exportedFile.size > MAX_BYTES) throw new Error('Edited video 50 MB se bada hai.');
      return { rendered: true };
    }
    if (!file || file !== clips[0].file) throw new Error('Selected video dobara choose karein.');
    var first = clips[0];
    var a = Number(start.value || 0), b = end.value === '' ? first.duration : Number(end.value);
    if (!Number.isFinite(a) || !Number.isFinite(b) || a < 0 || b <= a || b > first.duration) throw new Error('Trim time sahi nahi hai.');
    if (b - a > MAX_SECONDS) throw new Error('Final video 3 minute se lamba nahi ho sakta.');
    return { startSeconds: a, endSeconds: b, durationSeconds: b - a };
  };
  window.uranEditorPrepareUpload = async function () {
    if (mode === 'advanced') {
      if (!exportedFile) throw new Error('Pehle edited video render karein.');
      return exportedFile;
    }
    return clips[0].file;
  };
  window.uranEditorGetDeliveryUrl = function (url, edit) {
    if (!edit || edit.rendered || (edit.startSeconds <= 0 && edit.durationSeconds >= clips[0].duration)) return url;
    return String(url).replace('/upload/', '/upload/so_' + edit.startSeconds + ',du_' + edit.durationSeconds + '/');
  };
  window.uranEditorReset = function () {
    clips = [];
    musicFile = null;
    musicVolume = 0.35;
    filterName = 'none';
    transitionName = 'cut';
    playbackSpeed = 1;
    captionText = '';
    clipCounter = 0;
    exportedFile = null;
    fileInput.value = '';
    start.value = '0';
    end.value = '';
    addMore.value = '';
    transition.value = 'cut';
    filter.value = 'none';
    speed.value = '1';
    caption.value = '';
    music.value = '';
    volume.value = '35';
    volumeValue.value = '35%';
    volumeValue.textContent = '35%';
    if (previewUrl) URL.revokeObjectURL(previewUrl);
    previewUrl = '';
    preview.pause();
    preview.removeAttribute('src');
    preview.load();
    preview.hidden = true;
    invalidateExport();
    clipList.replaceChildren();
    clipStatus.textContent = 'Abhi koi clip nahi hai.';
    setMode('simple');
    panel.hidden = true;
    announce('Pehle MP4 ya WebM video choose karein.');
    document.dispatchEvent(new CustomEvent('indian-uran-editor-ready', { detail: { ready: false, clipCount: 0 } }));
  };
  setMode('simple');
})();