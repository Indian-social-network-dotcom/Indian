/* Indian Contact page: loaded only when the user opens Contact. */
(function(){
  'use strict';
  window.indianRenderContactPage=function(section){
    if(!section||section.dataset.pageBuilt==='true')return;
    section.setAttribute('aria-labelledby','indianContactTitle');
    section.innerHTML=`
      <h2 id="indianContactTitle">Contact Indian</h2>
      <p>Send a message to the Indian team.</p>
      <p class="indian-contact-email">Email: <a href="mailto:sadrealamsjwgbe@gmail.com">sadrealamsjwgbe@gmail.com</a></p>
      <p id="indianContactStatus" class="indian-contact-status" role="status" aria-live="polite">Submitting this form opens your default email app with the message ready to send. You must press Send in that app.</p>
      <form id="indianContactForm" class="indian-contact-form">
        <div>
          <label for="contactName">Name</label>
          <input id="contactName" name="name" type="text" maxlength="80" autocomplete="name" required>
        </div>
        <div>
          <label for="contactReplyAddress">Email or Mobile Number</label>
          <input id="contactReplyAddress" name="replyAddress" type="text" maxlength="120" autocomplete="email" placeholder="Enter your email address or mobile number" required>
        </div>
        <div>
          <label for="contactSubject">Subject</label>
          <input id="contactSubject" name="subject" type="text" maxlength="120" required>
        </div>
        <div>
          <label for="contactMessage">Your Message</label>
          <textarea id="contactMessage" name="message" maxlength="3000" required></textarea>
        </div>
        <button type="submit" class="action">Send Message</button>
      </form>`;
    var form=section.querySelector('#indianContactForm');
    form.addEventListener('submit',function(event){
      event.preventDefault();
      var data=new FormData(form);
      var subject=String(data.get('subject')||'Contact message from Indian website');
      var body=[
        'Name: '+String(data.get('name')||''),
        'Email or Mobile: '+String(data.get('replyAddress')||''),
        '',
        'Message:',
        String(data.get('message')||'')
      ].join('\n');
      var mailto='mailto:sadrealamsjwgbe@gmail.com?subject='+encodeURIComponent(subject)+'&body='+encodeURIComponent(body);
      var status=section.querySelector('#indianContactStatus');
      if(status)status.textContent='Your email app should open with the message prepared. Check the details and press Send there. If no email app opens, use the email address shown above.';
      window.location.href=mailto;
    });
    section.dataset.pageBuilt='true';
  };
})();