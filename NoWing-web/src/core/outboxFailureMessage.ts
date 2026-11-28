export function outboxFailureMessage(error: unknown) {
 const code=String((error as {code?:string})?.code||(error as Error)?.message||'')
 if(code==='MESSAGE_REQUEST_PENDING'||code==='FRIEND_REQUEST_PENDING') return 'Podrás escribir de nuevo cuando esta persona acepte o responda.'
 if(code==='MESSAGE_REQUEST_REJECTED'||code==='FRIEND_REQUEST_REJECTED') return 'Esta persona rechazó la solicitud de mensaje.'
 if(code==='CHAT_BLOCKED_BY_RECIPIENT') return 'No puedes enviar mensajes a esta persona.'
 if(code==='CHAT_MEDIA_REFERENCE_FORBIDDEN'||code==='COLLECTION_MEDIA_REFERENCE_FORBIDDEN') return 'Este archivo ya no está disponible para enviar. Adjunta otra copia o elige otro sticker.'
 if(code==='AUTH_REQUIRED'||code==='INVALID_TOKEN') return 'Vuelve a iniciar sesión para enviar el mensaje. Tu mensaje sigue guardado aquí.'
 if(code==='CHAT_ACCESS_DENIED'||code==='COLLECTION_ACCESS_DENIED') return 'Ya no tienes acceso a esta conversación.'
 if(code==='OUTBOX_UPLOAD_TEMPORARILY_UNAVAILABLE') return 'Las subidas no están disponibles en este momento. Tu archivo sigue guardado. Reintenta más tarde.'
 if(code==='STORAGE_SCAN_LIMIT_EXCEEDED'||code==='STORAGE_SCAN_TIMEOUT') return 'No se completó la verificación del archivo. Puedes reintentar sin volver a adjuntarlo.'
 if(code==='UNSUPPORTED_OR_MISMATCHED_MEDIA_TYPE') return 'El formato del archivo no coincide con su extensión. Reintenta con la web actualizada; si continúa, guarda otra copia del documento y adjúntala.'
 if(code==='EXECUTABLE_UPLOAD_BLOCKED') return 'No se permite enviar archivos ejecutables. Adjunta un documento o un archivo de datos.'
 if(code==='FILE_REQUIRED') return 'El archivo está vacío o no se pudo leer. Guarda otra copia y vuelve a adjuntarla.'
 if(code==='STORAGE_ARCHIVE_ENCRYPTED') return 'El archivo comprimido tiene contraseña. Adjunta una copia sin contraseña para poder verificarla.'
 if(code==='STORAGE_FILE_REJECTED') return 'El archivo no superó la revisión de seguridad. Adjunta otra copia del archivo.'
 if(code==='MESSAGE_VIDEO_DURATION_TOO_LONG') return 'Los videos de mensajes pueden durar hasta 10 minutos.'
 if(code==='UPLOAD_TOO_LARGE') return 'Este archivo supera el tamaño permitido. Selecciona uno más pequeño.'
 if(Number((error as {status?:number})?.status)===403) return 'No se pudo enviar este archivo a la conversación. Comprueba que todavía tienes acceso.'
 return 'No se envió. Reintenta o adjunta otra copia.'
}

export function messageDeliveryFeedback(stored: string | undefined) {
 if(!stored || stored.startsWith('No se pudo enviar este mensaje.')) return outboxFailureMessage(null)
 if(/^[A-Z][A-Z_0-9]+$/.test(stored)) return outboxFailureMessage(new Error(stored))
 return /https?:\/\/|SQLSTATE|stack:|Bearer /i.test(stored) ? outboxFailureMessage(null) : stored
}
