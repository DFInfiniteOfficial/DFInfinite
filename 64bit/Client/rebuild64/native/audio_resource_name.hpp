#pragma once
#include <stdexcept>
#include <string>
namespace df64::audio {
// SoundInformation FileName uses a single slash as the legacy audio resource root.
// It is a virtual name, never a Windows absolute path. Do not use for XML filenames.
inline std::string audioResourceName(std::string value){
    for(auto& c:value){if(c=='\\')c='/';else if(c>='A'&&c<='Z')c=static_cast<char>(c-'A'+'a');}
    if(!value.empty()&&value.front()=='/')value.erase(0,1);
    if(value.empty()||value.front()=='/'||value.find_first_of(":*?\"<>|")!=std::string::npos||value.find('\0')!=std::string::npos)
        throw std::runtime_error("unsafe audio resource name");
    if(value.rfind("audio/",0)==0)value.erase(0,6);
    if(value.empty())throw std::runtime_error("empty audio resource name");
    size_t begin=0;
    while(begin<value.size()){
        const auto end=value.find('/',begin);const auto part=value.substr(begin,end==std::string::npos?end:end-begin);
        if(part.empty()||part=="."||part==".."||part.back()=='.'||part.back()==' ')
            throw std::runtime_error("audio resource path traversal or Windows alias");
        if(end==std::string::npos)break;begin=end+1;
    }
    if(value.back()=='/')throw std::runtime_error("audio resource names a directory");
    return value;
}
}
