/* Indian Feedback page: loaded only when the user opens Feedback. */
(function(){
  'use strict';
  window.indianRenderFeedbackPage=function(section){
    if(!section||section.dataset.pageBuilt==='true')return;
    section.setAttribute('aria-labelledby','indianFeedbackTitle');
    section.innerHTML=`
      <h2 id="indianFeedbackTitle">Website Feedback</h2>
      <p>Share a suggestion or report a problem with Indian.</p>
      <p class="indian-feedback-privacy-note">Feedback is submitted as a “Website feedback” Help Request and is visible to Indian users. Do not include passwords or private information.</p>
      <label for="indianFeedbackText">Your feedback</label>
      <textarea id="indianFeedbackText" rows="5" maxlength="2000" placeholder="Write your feedback or describe the problem…" style="display:block;width:100%;max-width:760px;box-sizing:border-box;margin:8px 0;padding:12px;border:1px solid #cbd5e1;border-radius:10px;"></textarea>
      <p id="indianFeedbackStatus" role="status" aria-live="polite"></p>
      <div class="indian-feedback-actions">
        <button type="button" class="action" onclick="submitIndianFeedback()">Submit feedback</button>
        <button type="button" class="action" onclick="openIndianHome()">Back to Home</button>
      </div>`;
    section.dataset.pageBuilt='true';
  };
})();