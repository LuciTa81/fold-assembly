import { modes } from './model.js';
export function assemblyTools(change,read) {
  return [{
    name:'setAssemblyView',
    description:'Change the phone assembly on the glasses. 조립=assembled, 분해=exploded, 배터리를 들면 battery, 단면=section.',
    parameters:{type:'object',properties:{mode:{type:'string',enum:modes}},required:['mode'],additionalProperties:false},
    execute({mode},{signal}) {
      signal.throwIfAborted();
      if(!modes.includes(mode)) throw new Error('Unknown scene');
      change(mode);
      return read();
    }
  },{
    name:'readAssembly',
    description:'Read the current diagram, tracking status and parts ordered from bottom to top.',
    parameters:{type:'object',properties:{},required:[],additionalProperties:false},
    execute(_,{signal}) { signal.throwIfAborted(); return read(); }
  }];
}
