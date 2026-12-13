/* Dedicated, accessible Uran comments page for desktop and mobile. */
(function(){
 'use strict';
 var page=null,activeVideoId='',returnFocus=null,historyOpen=false;
 function make(tag,cls,text){var n=document.createElement(tag);if(cls)n.className=cls;if(text!==undefined)n.textContent=text;return n;}
 function safe(v,f){return String(v||f||'');}
 function avatar(row,name){
  if(row.photoURL){var img=make('img','uran-comments-avatar');img.src=row.photoURL;img.alt=name+' profile photo';return img;}
  return make('span','uran-comments-avatar uran-comments-fallback',safe(name,'I').trim().charAt(0).toUpperCase()||'I');
 }
 function closePage(fromPop){
  if(!page)return;
  var old=page;page=null;old.remove();document.body.classList.remove('uran-comments-page-open');
  if(historyOpen&&!fromPop){historyOpen=false;history.back();}else historyOpen=false;
  if(returnFocus&&document.contains(returnFocus))returnFocus.focus();
  returnFocus=null;activeVideoId='';
 }
 function addHistory(){
  try{history.pushState(Object.assign({},history.state||{},{indianUranComments:true}),'',location.href);historyOpen=true;}catch(e){historyOpen=false;}
 }
 function statusNode(){return page&&page.querySelector('.uran-comments-status');}
 function setStatus(msg){var n=statusNode();if(n)n.textContent=msg;}
 function renderReply(reply,target){
  var name=safe(reply.displayName,'Indian user'),row=make('article','uran-comments-reply');
  row.appendChild(avatar(reply,name));var body=make('div','uran-comments-copy');body.appendChild(make('strong','',name));body.appendChild(make('p','',safe(reply.text,'')));row.appendChild(body);target.appendChild(row);
 }
 async function renderComment(comment,target,creatorUid,videoId){
  var name=safe(comment.displayName,'Indian user'),row=make('article','uran-comments-item');
  row.appendChild(avatar(comment,name));var body=make('div','uran-comments-copy');body.appendChild(make('strong','uran-comments-name',name));body.appendChild(make('p','uran-comments-text',safe(comment.text,'')));
  var replies=make('div','uran-comments-replies');replies.setAttribute('aria-label','Replies');body.appendChild(replies);
  if(String(window.firebaseCurrentUid||'')===String(creatorUid||'')){
   var replyBtn=make('button','uran-comments-reply-button','Reply');replyBtn.type='button';replyBtn.addEventListener('click',function(){var form=make('form','uran-comments-reply-form');var input=make('textarea','');input.rows=2;input.maxLength=1000;input.required=true;input.placeholder='Reply likhein…';input.setAttribute('aria-label','Write a reply to '+name);var send=make('button','action','Reply bhejein');send.type='submit';form.append(input,send);replyBtn.replaceWith(form);input.focus();
    form.addEventListener('submit',async function(e){e.preventDefault();if(!input.value.trim())return;send.disabled=true;try{await window.indianUranAddCommentReply(videoId,comment.id,input.value);var updated=await window.indianUranGetCommentReplies(videoId,comment.id);replies.replaceChildren();updated.forEach(function(r){renderReply(r,replies);});form.remove();setStatus('Reply bhej diya gaya.');}catch(err){setStatus('Reply nahi bheja gaya: '+safe(err.message,'Error'));send.disabled=false;}});
   });body.appendChild(replyBtn);
  }
  row.appendChild(body);target.appendChild(row);
  try{var list=await window.indianUranGetCommentReplies(videoId,comment.id);list.forEach(function(r){renderReply(r,replies);});}catch(e){console.warn('Uran replies could not load',e);}
 }
 async function loadComments(videoId){
  var list=page.querySelector('.uran-comments-list');list.replaceChildren(make('p','uran-comments-loading','Comments load ho rahe hain…'));
  try{
   var data=await window.indianUranGetSocialData(videoId);list.replaceChildren();
   if(!data.comments.length)list.appendChild(make('p','uran-comments-empty','Abhi koi comment nahi hai. Pehla comment aap karein.'));
   for(var i=0;i<data.comments.length;i++)await renderComment(data.comments[i],list,data.creatorUid,videoId);
   page.querySelector('.uran-comments-title').textContent='Comments ('+data.comments.length+')';
   var composer=page.querySelector('.uran-comments-composer');composer.hidden=!window.firebaseCurrentUid;
   if(!window.firebaseCurrentUid)setStatus('Comment karne ke liye sign in karein.');
  }catch(error){list.replaceChildren(make('p','uran-comments-error','Comments load nahi ho sake: '+safe(error.message,'Error')));}
 }
 function open(videoId,source){
  if(!videoId)return;
  if(page)closePage(true);
  activeVideoId=String(videoId);returnFocus=source||document.activeElement;
  page=make('section','uran-comments-page');page.id='uranCommentsPage';page.setAttribute('role','dialog');page.setAttribute('aria-modal','true');page.setAttribute('aria-labelledby','uranCommentsPageTitle');page.tabIndex=-1;
  var header=make('header','uran-comments-header'),back=make('button','uran-comments-back','← Back');back.type='button';back.setAttribute('aria-label','Go back to previous page');back.addEventListener('click',function(){closePage(false);});header.appendChild(back);
  var title=make('h1','uran-comments-title','Comments');title.id='uranCommentsPageTitle';header.appendChild(title);page.appendChild(header);
  var list=make('div','uran-comments-list');list.setAttribute('aria-label','Comments list');page.appendChild(list);
  var composer=make('form','uran-comments-composer');composer.hidden=true;
  var input=make('textarea','uran-comments-input');input.rows=2;input.maxLength=1000;input.placeholder='Comment likhein…';input.required=true;input.setAttribute('aria-label','Write a comment');
  var tools=make('div','uran-comments-compose-tools'),emoji=make('button','uran-comments-emoji','😊 Emoji');emoji.type='button';emoji.setAttribute('aria-expanded','false');emoji.setAttribute('aria-label','Open emoji picker');
  var send=make('button','action uran-comments-send','Comment bhejein');send.type='submit';tools.append(emoji,send);
  var picker=make('div','uran-comments-emoji-picker');picker.hidden=true;picker.setAttribute('aria-label','Choose an emoji');
  ['😀','😃','😄','😁','😆','😂','🤣','😊','😍','🥰','😘','😎','🤗','🤔','😢','😭','😡','👍','👎','👏','🙏','❤️','💖','🔥','🎉','🌹','💯','✨','😇','🤝'].forEach(function(symbol){var b=make('button','uran-comments-emoji-option',symbol);b.type='button';b.setAttribute('aria-label','Insert '+symbol);b.addEventListener('click',function(){var start=input.selectionStart,end=input.selectionEnd;input.setRangeText(symbol,start,end,'end');input.focus();});picker.appendChild(b);});
  emoji.addEventListener('click',function(){picker.hidden=!picker.hidden;emoji.setAttribute('aria-expanded',String(!picker.hidden));if(!picker.hidden)picker.querySelector('button').focus();});
  composer.append(input,tools,picker);composer.addEventListener('submit',async function(e){e.preventDefault();if(!input.value.trim())return;if(!window.firebaseCurrentUid){setStatus('Comment karne ke liye sign in karein.');return;}send.disabled=true;try{await window.indianUranAddComment(activeVideoId,input.value);input.value='';picker.hidden=true;emoji.setAttribute('aria-expanded','false');await loadComments(activeVideoId);setStatus('Comment bhej diya gaya.');}catch(error){setStatus('Comment nahi bheja gaya: '+safe(error.message,'Error'));}finally{send.disabled=false;}});
  page.appendChild(composer);var status=make('p','uran-comments-status');status.setAttribute('role','status');status.setAttribute('aria-live','polite');page.appendChild(status);
  document.body.appendChild(page);document.body.classList.add('uran-comments-page-open');addHistory();page.focus();loadComments(activeVideoId);
 }
 window.indianOpenUranCommentsPage=open;
 window.addEventListener('popstate',function(){if(page)closePage(true);});
 document.addEventListener('keydown',function(e){if(!page)return;if(e.key==='Escape'){e.preventDefault();closePage(false);}});
})();
